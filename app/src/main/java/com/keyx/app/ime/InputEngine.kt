package com.keyx.app.ime

import android.view.KeyEvent
import com.keyx.app.predict.LearnedModel
import com.keyx.app.predict.Strip
import com.keyx.app.predict.Suggester
import com.keyx.app.predict.Suggestion
import com.keyx.app.predict.Touch

/** The text field, as the engine sees it. The service adapts an InputConnection to it. */
interface Editor {
    fun before(n: Int): String
    fun after(n: Int): String
    fun setComposing(text: String)
    fun finishComposing()
    fun commit(text: String)
    fun deleteBefore(n: Int)
    /** Make [word], the text just before the cursor, the composing region — without rewriting it. */
    fun composeBefore(word: String)
    fun key(keyCode: Int)
    fun editorAction(action: Int)
    fun capsMode(reqModes: Int): Int
    fun batch(block: () -> Unit)
}

data class EngineOptions(
    val autocorrect: Boolean = true,
    val predictions: Boolean = true,
    val emojiPredictions: Boolean = true,
    val autoCaps: Boolean = true,
    val doubleSpacePeriod: Boolean = true,
    val spaceAfterPunctuation: Boolean = true,
)

enum class Shift { OFF, ONCE, LOCKED }

/**
 * Every editing decision the keyboard makes: the word being composed, when
 * autocorrect fires and how backspace undoes it, auto-caps, smart punctuation,
 * swiped words and what gets learned. No Android views, so all of it is tested
 * on the JVM against a fake editor.
 */
class InputEngine(
    private val learned: LearnedModel,
    private val onLearned: () -> Unit = {},
) {
    var editor: Editor? = null
    var suggester: Suggester? = null
    var options = EngineOptions()
    var policy = FieldPolicy.from(android.text.InputType.TYPE_CLASS_TEXT, 0)
    var listener: (() -> Unit)? = null

    var shift = Shift.OFF
        private set
    private var autoShifted = false

    var strip: Strip = Strip.EMPTY
        private set

    /** The keys are a grid of whole words, so the strip carries enough of them to fill it. */
    var wordGrid = false
        set(v) { if (field != v) { field = v; refreshStrip() } }

    private val composing = StringBuilder()
    val composingText: String get() = composing.toString()

    /**
     * Where each letter of the composing word was touched, for the suggester's
     * touch model. Valid only while [touchWord] still is the composing word: any
     * other rewrite of the word (adopting, swiping, picking) leaves it stale, and
     * stale touches are simply not used.
     */
    private val touches = ArrayList<Touch?>()
    private var touchWord = ""

    private fun currentTouches(): List<Touch?>? =
        touches.takeIf { it.size == composing.length && touchWord.equals(composing.toString(), ignoreCase = true) }

    /** The word before the composing one, read once when the word starts. */
    private var composingPrevious: String? = null

    /** The composing word came from a swipe: it is committed whole, and backspace removes it whole. */
    private var fromGesture = false
    private var gestureAlternatives: List<String> = emptyList()

    /** [prefix] is what else goes back before the word: the left half of a rejoined one. */
    private data class Correction(val original: String, val replacement: String, val separator: String, val prefix: String = "")
    private var lastCorrection: Correction? = null

    /** A word the operator reverted a correction on; it is not corrected again this time. */
    private var keepAsTyped: String? = null

    /** The word the last space committed: [typed] before any correction, [learned] what was learned from it. */
    private data class Spaced(val typed: String, val committed: String, val previous: String?, val learned: List<String>, val high: Boolean)
    private var lastSpaced: Spaced? = null
    private var spaceHigh = false

    /** (zone, miss) for each letter of the last word; learned once the next word says it stood. */
    private val pendingAim = ArrayList<Pair<Int, Touch>>()

    private fun dropPending() {
        pendingAim.clear()
        lastSpaced = null
    }

    /** The space bar was touched in its upper third, where a letter above it is missed. */
    private fun Touch?.isHigh() = this != null && dy < -0.17f

    /** The composing word and the one before it, when together they are one word a space cut in two. */
    private fun rejoined(): String? {
        val ed = editor ?: return null
        val left = lastSpaced ?: return null
        if (fromGesture || composing.isEmpty() || !policy.autocorrect || !options.autocorrect) return null
        val typed = composing.toString()
        if (typed == keepAsTyped) return null
        val cut = left.committed + " "
        val before = ed.before(64)
        val start = before.length - cut.length - typed.length
        if (!before.endsWith(cut + typed) || (start > 0 && !before[start - 1].isWhitespace())) return null
        return suggester?.rejoin(left.typed, typed, left.high)
    }

    /** Replaces the cut word with [whole]. The caller is in a batch. */
    private fun commitRejoined(ed: Editor, whole: String, separator: String) {
        val left = lastSpaced!!
        val typed = composing.toString()
        if (policy.learn && language.isNotEmpty()) {
            var p = left.previous
            for (w in left.learned) { learned.unlearn(language, p, w); p = w }
        }
        ed.setComposing("")
        ed.deleteBefore(left.committed.length + 1)
        ed.commit(whole + separator)
        composing.setLength(0)
        recased = null
        domainDot = null
        keepAsTyped = null
        lastCorrection = Correction(typed, whole, separator, prefix = left.committed + " ")
        dropPending()
        learn(left.previous, whole)
    }

    private fun flushAim() {
        for ((zone, miss) in pendingAim) learned.aim.learn(zone, miss.dx, miss.dy)
        pendingAim.clear()
    }

    /** Once [word] stands, each letter's touch says how far the finger lands from the letter meant. */
    private fun noteAim(typed: String, word: String, at: List<Touch?>?) {
        val sg = suggester ?: return
        if (!policy.learn || at == null || typed.length != word.length || ' ' in word || !sg.isKnown(word)) return
        for (i in typed.indices) {
            val t = at[i] ?: continue
            if (t.zone < 0) continue
            sg.missFrom(typed[i], t, word[i])?.let { pendingAim += t.zone to it }
        }
    }

    /** The space before the cursor was inserted after a word, so punctuation may swap with it. */
    private var autoSpace = false
    private var lastWasSpace = false

    /**
     * The space before the cursor was added after a punctuation mark: a digit takes
     * it back ("3.14", "1,000", "10:30"), and a space or enter doesn't double it.
     */
    private var spaceAfterMark = false

    /** That mark was swapped with the space after a word ("lol :" -> "lol: "): the mark, else null. */
    private var swappedMark: String? = null

    /**
     * A "." just got its space after a run of text that may be a domain name: if the next
     * word is a top-level domain, "dry. Ai" was "dry.ai" all along, and is rewritten so.
     * [committed] is the run as it stands, [typed] as it was typed before any autocorrect.
     */
    private data class DomainDot(val committed: String, val typed: String)
    private var domainDot: DomainDot? = null

    /** The composing word as shift last re-cased it, and which case that was; see [onShift]. */
    private var recased: String? = null
    private var recaseStep = 0

    /**
     * The word as it was before one press of shift re-cased it. A letter typed next
     * means the press was for that letter — "camel", shift, "c" is "camelC" — so the
     * word goes back to this and the letter comes in capital.
     */
    private var camelFrom: String? = null

    private val language: String get() = suggester?.language ?: ""

    fun startInput(policy: FieldPolicy) {
        this.policy = policy
        dropPending()
        composing.clear()
        fromGesture = false
        lastCorrection = null
        keepAsTyped = null
        autoSpace = false
        lastWasSpace = false
        spaceAfterMark = false
        domainDot = null
        if (shift != Shift.LOCKED) shift = Shift.OFF
        refreshCaps()
        refreshStrip()
    }

    // ---- keys -------------------------------------------------------------

    fun onText(text: String, touch: Touch? = null) {
        val ed = editor ?: return
        val markSpace = takeMarkSpace(ed)
        val swapped = swappedMark.takeIf { markSpace && ed.before(2) == "$it " }
        if (text.length == 1 && isWordChar(text[0], composing.isNotEmpty())) {
            val camel = camelFrom?.takeIf { !fromGesture && composing.toString() == recased }
            camelFrom = null
            ed.batch {
                if (markSpace && text[0].isDigit() && ed.before(2).take(1) in listOf(".", ",", ":")) ed.deleteBefore(1)
                if (camel != null) {
                    composing.setLength(0)
                    composing.append(camel)
                    recased = null
                }
                if (fromGesture) commitComposing(" ", correct = false)
                // Letters typed onto the end of a word extend that word: erase "Boating"
                // back to "Boa", type "ring", and the word is "Boaring", not "ring".
                if (composing.isEmpty()) adoptWordBeforeCursor()
                if (composing.isEmpty()) composingPrevious = previousWordIn(ed.before(64))
                if (currentTouches() == null) {
                    touches.clear()
                    repeat(composing.length) { touches.add(null) }
                }
                composing.append(if (camel != null) text.uppercase() else applyShift(text))
                while (touches.size < composing.length) touches.add(touch)
                touchWord = composing.toString()
                ed.setComposing(composing.toString())
            }
            if (shift == Shift.ONCE) shift = Shift.OFF
            lastCorrection = null
            autoSpace = false
            lastWasSpace = false
        } else {
            ed.batch {
                // Inside a web address or an email address, punctuation is part of it:
                // no correction, and no space after the mark.
                val address = isAddress(tokenBefore(ed.before(64))) ||
                    (text == ":" && composing.toString().lowercase() in SCHEMES)
                commitComposing("", correct = !fromGesture && !address && text in CORRECTING_PUNCTUATION)
                if (text in SWAPPING_PUNCTUATION && autoSpace && ed.before(1) == " ") {
                    // "word ." -> "word. " — the space the keyboard added moves after the mark.
                    ed.deleteBefore(1)
                    ed.commit("$text ")
                    autoSpace = true
                    spaceAfterMark = spacesAfterMarks()
                    swappedMark = text
                } else if (text in SWAPPING_PUNCTUATION && spacesAfterMarks() && !address && endsAMarkable(ed.before(1))) {
                    // "word," -> "word, " — the next word needs no space key.
                    if (text == ".") domainDot = domainDotBefore(ed.before(64))
                    ed.commit("$text ")
                    autoSpace = true
                    spaceAfterMark = true
                    swappedMark = null
                } else {
                    if (markSpace && text in FACES && ed.before(2).take(1) in listOf(":", ";") && (swapped != null || text in "()")) {
                        // ":)" and ";)" are faces, not a sentence: "lol :" then ")" is "lol :) ",
                        // the colon's space given back to the word.
                        if (swapped != null) {
                            ed.deleteBefore(2)
                            ed.commit(" $swapped$text ")
                        } else {
                            ed.deleteBefore(1)
                            ed.commit("$text ")
                        }
                        spaceAfterMark = true
                        swappedMark = null
                    } else if (markSpace && text == "/") {
                        // "https:" then "/": a protocol, not a sentence.
                        ed.deleteBefore(1)
                        ed.commit(text)
                    } else if (markSpace && text in CLOSING_BRACKETS) {
                        // "(see above.)": the bracket closes up against the mark.
                        ed.deleteBefore(1)
                        ed.commit("$text ")
                        spaceAfterMark = true
                        swappedMark = null
                    } else {
                        ed.commit(text)
                    }
                    autoSpace = false
                }
            }
            lastWasSpace = false
            if (shift == Shift.ONCE && !autoShifted) shift = Shift.OFF
        }
        refreshCaps()
        refreshStrip()
    }

    fun onSpace(touch: Touch? = null) {
        val ed = editor ?: return
        spaceHigh = touch.isHigh()
        if (takeMarkSpace(ed) && composing.isEmpty()) {
            // The mark already brought its space; this one is the habit of typing it —
            // and says the dot ended a sentence, not a domain name.
            domainDot = null
            lastWasSpace = false
            finishSpace()
            return
        }
        ed.batch {
            when {
                composing.isNotEmpty() -> {
                    commitComposing(" ", correct = !fromGesture)
                    autoSpace = true
                }
                options.doubleSpacePeriod && lastWasSpace && autoSpace && endsWithWordThenSpace(ed.before(2)) -> {
                    ed.deleteBefore(1)
                    ed.commit(". ")
                    autoSpace = true
                    lastWasSpace = false
                    finishSpace()
                    return@batch
                }
                else -> {
                    ed.commit(" ")
                    autoSpace = false
                }
            }
            lastWasSpace = true
        }
        finishSpace()
    }

    private fun finishSpace() {
        if (shift == Shift.ONCE && !autoShifted) shift = Shift.OFF
        refreshCaps()
        refreshStrip()
    }

    fun onEnter() {
        val ed = editor ?: return
        val markSpace = takeMarkSpace(ed)
        ed.batch {
            if (markSpace && composing.isEmpty()) ed.deleteBefore(1)
            commitComposing("", correct = !fromGesture)
            flushAim()
            val action = policy.enterAction
            if (action != null) ed.editorAction(action) else ed.commit("\n")
        }
        autoSpace = false
        lastWasSpace = false
        refreshCaps()
        refreshStrip()
    }

    fun onBackspace() {
        val ed = editor ?: return
        spaceAfterMark = false
        dropPending()
        val undo = lastCorrection
        lastWasSpace = false
        if (undo != null && ed.before(undo.replacement.length + undo.separator.length) == undo.replacement + undo.separator) {
            // Backspace straight after a correction puts back what was typed, and keeps it.
            ed.batch {
                ed.deleteBefore(undo.replacement.length + undo.separator.length)
                if (undo.prefix.isNotEmpty()) ed.commit(undo.prefix)
                composingPrevious = previousWordIn(ed.before(64))
                composing.setLength(0)
                composing.append(undo.original)
                ed.setComposing(undo.original)
            }
            keepAsTyped = undo.original
            lastCorrection = null
            autoSpace = false
            refreshStrip()
            return
        }
        lastCorrection = null
        autoSpace = false
        when {
            fromGesture -> {
                composing.setLength(0)
                fromGesture = false
                ed.batch { ed.setComposing(""); ed.finishComposing() }
            }
            composing.isNotEmpty() -> {
                val valid = currentTouches() != null
                composing.setLength(composing.length - Character.charCount(composing.codePointBefore(composing.length)))
                if (valid) {
                    while (touches.size > composing.length) touches.removeAt(touches.size - 1)
                    touchWord = composing.toString()
                }
                ed.batch {
                    if (composing.isEmpty()) {
                        ed.setComposing("")
                        ed.finishComposing()
                    } else {
                        ed.setComposing(composing.toString())
                    }
                }
            }
            else -> {
                ed.key(KeyEvent.KEYCODE_DEL)
                resumeWord()
            }
        }
        refreshCaps()
        refreshStrip()
    }

    /** Backspace swiped left: the whole previous word, and the spaces after it. */
    fun onDeleteWord() {
        val ed = editor ?: return
        dropPending()
        spaceAfterMark = false
        lastCorrection = null
        autoSpace = false
        lastWasSpace = false
        if (composing.isNotEmpty()) {
            composing.setLength(0)
            fromGesture = false
            ed.batch { ed.setComposing(""); ed.finishComposing() }
        } else {
            val n = wordDeleteLength(ed.before(64))
            if (n > 0) ed.deleteBefore(n)
        }
        refreshCaps()
        refreshStrip()
    }

    fun onPick(s: Suggestion) {
        val ed = editor ?: return
        spaceAfterMark = false
        domainDot = null
        ed.batch {
            when (s.kind) {
                Suggestion.Kind.EMOJI -> {
                    if (composing.isNotEmpty()) {
                        // The emoji stands in for the word it was offered for: "piz" -> 🍕.
                        composing.setLength(0)
                        fromGesture = false
                        recased = null
                        ed.setComposing("")
                        val before = ed.before(1)
                        if (before.isNotEmpty() && !before[0].isWhitespace()) ed.commit(" ")
                    } else {
                        val before = ed.before(1)
                        if (before.isNotEmpty() && !before[0].isWhitespace()) ed.commit(" ")
                    }
                    ed.commit(s.text + " ")
                }
                Suggestion.Kind.PREDICTION -> {
                    if (composing.isNotEmpty()) commitComposing(" ", correct = false)
                    val before = ed.before(1)
                    if (before.isNotEmpty() && !before[0].isWhitespace()) ed.commit(" ")
                    val word = applyShift(s.text, wholeWord = true)
                    learn(previousWord(), word)
                    ed.commit("$word ")
                }
                else -> {
                    val word = s.text
                    val whole = if (s.kind == Suggestion.Kind.CORRECTION) rejoined()?.takeIf { it == word } else null
                    if (whole != null) {
                        commitRejoined(ed, whole, " ")
                        return@batch
                    }
                    dropPending()
                    // Tapping the word exactly as typed is how a new word is taught.
                    val weight = if (s.kind == Suggestion.Kind.TYPED) Suggester.KNOWN_AFTER else 1
                    val prev = previousWord()
                    composing.setLength(0)
                    fromGesture = false
                    ed.commit("$word ")
                    learn(prev, word, weight)
                }
            }
        }
        lastCorrection = null
        autoSpace = true
        lastWasSpace = false
        if (shift == Shift.ONCE && !autoShifted) shift = Shift.OFF
        refreshCaps()
        refreshStrip()
    }

    /** A swiped word, best candidate first. It is composed, not committed, until the next key. */
    fun onGesture(candidates: List<String>) {
        val ed = editor ?: return
        if (candidates.isEmpty()) return
        val shifted = candidates.map { applyShift(it, wholeWord = true) }
        spaceAfterMark = false
        ed.batch {
            if (composing.isNotEmpty()) {
                commitComposing(" ", correct = !fromGesture)
            } else {
                val b = ed.before(1)
                if (b.isNotEmpty() && (b[0].isLetterOrDigit() || b[0] in ".,!?;:")) ed.commit(" ")
            }
            composingPrevious = previousWordIn(ed.before(64))
            composing.append(shifted[0])
            ed.setComposing(composing.toString())
        }
        fromGesture = true
        gestureAlternatives = shifted
        lastCorrection = null
        autoSpace = false
        lastWasSpace = false
        if (shift == Shift.ONCE) shift = Shift.OFF
        refreshStrip()
    }

    fun onEmoji(emoji: String) {
        val ed = editor ?: return
        spaceAfterMark = false
        ed.batch {
            commitComposing(if (composing.isNotEmpty()) " " else "", correct = false)
            ed.commit(emoji)
        }
        autoSpace = false
        lastWasSpace = false
        refreshStrip()
    }

    fun onPaste(text: String) {
        val ed = editor ?: return
        spaceAfterMark = false
        ed.batch {
            commitComposing("", correct = false)
            ed.commit(text)
        }
        autoSpace = false
        lastWasSpace = false
        refreshCaps()
        refreshStrip()
    }

    fun onShift(doubleTap: Boolean) {
        // A double-tap is always caps lock: mid-word it also capitalizes the word so far.
        if (doubleTap && shift != Shift.LOCKED) {
            if (composing.isNotEmpty()) capsLockComposing()
            shift = Shift.LOCKED
            autoShifted = false
            listener?.invoke()
            return
        }
        // Caps lock is released as ever; otherwise shift on a word being typed re-cases it.
        if (composing.isNotEmpty() && shift != Shift.LOCKED) {
            recaseComposing()
            return
        }
        shift = when (shift) {
            Shift.OFF -> Shift.ONCE
            Shift.ONCE -> if (doubleTap) Shift.LOCKED else Shift.OFF
            Shift.LOCKED -> Shift.OFF
        }
        autoShifted = false
        listener?.invoke()
    }

    /** The cursor moved somewhere the engine did not put it — a tap in the text, an arrow key. */
    fun onCursorMoved() {
        val ed = editor ?: return
        dropPending()
        spaceAfterMark = false
        domainDot = null
        if (composing.isNotEmpty()) {
            ed.finishComposing()
            composing.setLength(0)
        }
        fromGesture = false
        lastCorrection = null
        autoSpace = false
        lastWasSpace = false
        refreshCaps()
        refreshStrip()
    }

    /** Long-press on a suggestion, confirmed: it is forgotten and not suggested again until taught. */
    fun onRemoveSuggestion(word: String) {
        if (language.isEmpty()) return
        if (keepAsTyped.equals(word, ignoreCase = true)) keepAsTyped = null
        learned.block(language, word)
        onLearned()
        refreshStrip()
    }

    fun onLanguageChanged() {
        keepAsTyped = null
        refreshStrip()
    }

    // ---- internals --------------------------------------------------------

    /**
     * Shift on a word being typed changes the word, not the next letter: ALL CAPS,
     * then lowercase, then Capitalized, round again. A case that would leave the
     * word as it is gets skipped, so every press shows a change.
     */
    private fun recaseComposing() {
        val ed = editor ?: return
        val word = composing.toString()
        var step = if (word == recased) recaseStep else -1
        camelFrom = if (step == -1) word else null
        var next = word
        for (i in 0 until RECASES) {
            step = (step + 1) % RECASES
            next = recase(word, step)
            if (next != word) break
        }
        if (next == word) return
        composing.setLength(0)
        composing.append(next)
        if (fromGesture) gestureAlternatives = gestureAlternatives.map { recase(it, step) }
        ed.batch { ed.setComposing(next) }
        recased = next
        recaseStep = step
        refreshStrip()
    }

    /** The word goes ALL CAPS, as a case picked with shift, so autocorrect keeps it. */
    private fun capsLockComposing() {
        val ed = editor ?: return
        val next = composing.toString().uppercase()
        camelFrom = null
        composing.setLength(0)
        composing.append(next)
        if (fromGesture) gestureAlternatives = gestureAlternatives.map { it.uppercase() }
        ed.batch { ed.setComposing(next) }
        recased = next
        recaseStep = 0
        refreshStrip()
    }

    private fun recase(word: String, step: Int): String = when (step) {
        0 -> word.uppercase()
        1 -> word.lowercase()
        else -> word.lowercase().replaceFirstChar { it.uppercaseChar() }
    }

    /** "camelCase", "iPhone": a capital inside a lowercase word was typed on purpose. */
    private fun innerCapital(word: String): Boolean =
        word.drop(1).any { it.isUpperCase() } && word.any { it.isLowerCase() }

    /** The case was picked with shift: autocorrect may fix the spelling, never the case. */
    private fun caseOnly(correction: String?): Boolean =
        correction != null && composing.toString() == recased && correction.equals(recased, ignoreCase = true)

    /** Whether the space before the cursor is one a mark added; clears the mark either way. */
    private fun takeMarkSpace(ed: Editor): Boolean {
        val was = spaceAfterMark && ed.before(1) == " "
        spaceAfterMark = false
        return was
    }

    /** Prose fields only: URLs, emails, passwords and raw-key fields get exactly what was typed. */
    private fun spacesAfterMarks(): Boolean = options.spaceAfterPunctuation && policy.suggest

    /** The run of text since the last whitespace — where an address would be. */
    private fun tokenBefore(before: String): String = before.takeLastWhile { !it.isWhitespace() }

    private fun domainDotBefore(before: String): DomainDot? {
        val run = tokenBefore(before)
        if (run.isEmpty() || !run.last().isLetterOrDigit()) return null
        val undo = lastCorrection
        val typed = if (undo != null && run.endsWith(undo.replacement)) run.dropLast(undo.replacement.length) + undo.original else run
        return DomainDot(run, typed)
    }

    /** "dry. Ai" being typed: the word after a domain's dot is a top-level domain. */
    private fun completesDomain(word: String): Boolean {
        val dot = domainDot ?: return false
        return isTopLevelDomain(word) && editor?.before(dot.committed.length + 2 + word.length) == dot.committed + ". " + word
    }

    private fun endsAMarkable(before: String): Boolean =
        before.isNotEmpty() && (before[0].isLetterOrDigit() || before[0] in CLOSING_BRACKETS || before[0] in "\"'’")

    private fun commitComposing(separator: String, correct: Boolean) {
        val ed = editor ?: return
        if (composing.isEmpty()) {
            if (separator.isNotEmpty()) ed.commit(separator)
            return
        }
        val typed = composing.toString()
        if (correct && separator == " ") {
            rejoined()?.let { commitRejoined(ed, it, separator); return }
        }
        // Another word follows, so the last one stood.
        flushAim()
        val at = currentTouches()?.toList()
        if (completesDomain(typed)) {
            // "dry. Ai" -> "dry.ai": the space and the capital were the sentence rules guessing wrong.
            val dot = domainDot!!
            ed.setComposing("")
            ed.deleteBefore(dot.committed.length + 2)
            ed.commit(dot.typed + "." + typed.lowercase() + separator)
            domainDot = null
            lastCorrection = null
            keepAsTyped = null
            composing.setLength(0)
            fromGesture = false
            return
        }
        domainDot = null
        val correction = if (correct && typed != keepAsTyped && !innerCapital(typed) && policy.autocorrect && options.autocorrect) {
            suggester?.forWord(typed, previousWord(), autocorrect = true, emojiOn = false, touches = currentTouches())?.autocorrect
                ?.takeUnless { ' ' in it && (separator != " " || !standsAlone(ed)) }
        } else {
            null
        }
        val word = if (caseOnly(correction)) typed else correction ?: typed
        val prev = previousWord()
        ed.commit(word + separator)
        lastCorrection = if (correction != null && correction != typed) Correction(typed, word, separator) else null
        // A split ("thisnis" -> "this is") is learned as the two words it is.
        var p = prev
        for (part in word.split(' ')) {
            learn(p, part, if (typed == keepAsTyped) Suggester.KNOWN_AFTER else 1)
            p = part
        }
        noteAim(typed, word, at)
        lastSpaced = if (separator == " " && !fromGesture && typed != keepAsTyped) {
            Spaced(typed, word, prev, word.split(' '), spaceHigh)
        } else {
            null
        }
        keepAsTyped = null
        composing.setLength(0)
        fromGesture = false
        recased = null
    }

    /**
     * The composing word is the whole token. "#lovethis", "@ofthe" and "a/ofthe" are tags,
     * handles and paths, and before a mark it may be a domain ("mybank.com"): those are
     * never split; only the space bar after a plain word is.
     */
    private fun standsAlone(ed: Editor): Boolean = tokenBefore(ed.before(64)).length <= composing.length

    private fun learn(previous: String?, word: String, weight: Int = 1) {
        if (!policy.learn || language.isEmpty()) return
        if (!LearnedModel.isLearnable(word)) return
        learned.learn(language, previous, word, weight)
        onLearned()
    }

    /** The word before the composing one, for pairs; null across sentence punctuation. */
    private fun previousWord(): String? {
        val ed = editor ?: return null
        if (composing.isNotEmpty()) return composingPrevious
        return previousWordIn(ed.before(64))
    }

    /** After a plain backspace, pick the word at the cursor back up so suggestions reappear. */
    private fun resumeWord() {
        if (policy.suggest) adoptWordBeforeCursor()
    }

    /**
     * The word ending at the cursor becomes the composing word, in place. The text is
     * not deleted and re-set: on a phone the field reports those two edits late, the
     * late report reads as the user moving the cursor, and the word was dropped again —
     * so typing on went into a new word that knew nothing of the letters before it.
     */
    private fun adoptWordBeforeCursor() {
        val ed = editor ?: return
        if (!policy.suggest) return
        val after = ed.after(1)
        if (after.isNotEmpty() && isWordChar(after[0], true)) return
        val before = ed.before(48)
        var i = before.length
        while (i > 0 && isWordChar(before[i - 1], true)) i--
        val word = before.substring(i)
        // A word that fills the whole window may be longer than it; leave it alone.
        if (word.isEmpty() || word.length == before.length && before.length == 48) return
        if (!isWordChar(word[0], false)) return
        composingPrevious = previousWordIn(before.dropLast(word.length))
        ed.composeBefore(word)
        composing.append(word)
    }

    private fun applyShift(text: String, wholeWord: Boolean = false): String = when (shift) {
        Shift.OFF -> text
        Shift.ONCE -> if (wholeWord) text.replaceFirstChar { it.uppercaseChar() } else text.uppercase()
        Shift.LOCKED -> text.uppercase()
    }

    private fun refreshCaps() {
        if (shift == Shift.LOCKED) return
        val ed = editor
        val want = ed != null && options.autoCaps && policy.capsMode != 0 && composing.isEmpty() &&
            ed.capsMode(policy.capsMode) != 0
        if (want) {
            shift = Shift.ONCE
            autoShifted = true
        } else if (autoShifted) {
            shift = Shift.OFF
            autoShifted = false
        } else if (shift == Shift.OFF) {
            autoShifted = false
        }
    }

    fun refreshStrip() {
        val sg = suggester
        sg?.extraCount = if (wordGrid) Suggester.GRID_EXTRA else Suggester.EXTRA
        strip = when {
            !policy.suggest || !options.predictions || sg == null -> Strip.EMPTY
            fromGesture -> Strip(
                left = gestureAlternatives.getOrNull(1)?.let { Suggestion(it, Suggestion.Kind.COMPLETION) },
                center = Suggestion(composing.toString(), Suggestion.Kind.TYPED),
                right = gestureAlternatives.getOrNull(2)?.let { Suggestion(it, Suggestion.Kind.COMPLETION) },
                extra = gestureAlternatives.drop(3).take(sg?.extraCount ?: Suggester.EXTRA).map { Suggestion(it, Suggestion.Kind.COMPLETION) },
            )
            composing.isNotEmpty() -> sg.forWord(
                composing.toString(),
                previousWord(),
                autocorrect = policy.autocorrect && options.autocorrect && composing.toString() != keepAsTyped &&
                    !innerCapital(composing.toString()) &&
                    !completesDomain(composing.toString()),
                emojiOn = options.emojiPredictions,
                touches = currentTouches(),
            )
            else -> sg.predictNext(previousWord(), options.emojiPredictions)
        }.let {
            // A word a space cut in two: the center is the whole word, as space will write it.
            val whole = if (policy.suggest && options.predictions && sg != null) rejoined() else null
            if (whole == null) it else it.copy(
                left = Suggestion(composingText, Suggestion.Kind.TYPED),
                center = Suggestion(whole, Suggestion.Kind.CORRECTION),
                autocorrect = whole,
            )
        }.let {
            // What the strip promises is what space does: no split inside a tag or a path.
            val e = editor
            val split = it.autocorrect
            if (split != null && ' ' in split && e != null && !standsAlone(e)) {
                it.copy(left = it.center, center = Suggestion(composingText, Suggestion.Kind.TYPED), autocorrect = null)
            } else {
                it
            }
        }.let { if (caseOnly(it.autocorrect)) it.copy(left = null, center = Suggestion(composingText, Suggestion.Kind.TYPED), autocorrect = null) else it }
        listener?.invoke()
    }

    companion object {
        private const val RECASES = 3
        private const val CORRECTING_PUNCTUATION = ".,!?;:)]}\"'"
        private const val SWAPPING_PUNCTUATION = ".,!?;:"
        private const val CLOSING_BRACKETS = ")]}"
        private const val FACES = ")(/|\\"

        /** "https:" is a protocol about to get its "//", not a word to correct. */
        private val SCHEMES = setOf("http", "https", "ftp", "sftp", "ftps", "ssh", "git", "file", "ws", "wss")

        /**
         * Top-level domains that are not also everyday words: "is", "it", "me", "no",
         * "to", "us" would turn the start of a sentence into an address.
         */
        private val TOP_LEVEL_DOMAINS = setOf(
            "com", "net", "org", "edu", "gov", "mil", "int", "io", "ai", "co", "dev", "app", "info", "biz",
            "xyz", "gg", "tv", "fm", "ly", "cc", "ws", "tk", "md", "gl", "uk", "de", "ru", "fr", "jp", "cn",
            "ca", "au", "nz", "ie", "nl", "ch", "es", "eu", "pl", "br", "se", "dk", "fi", "kr", "mx", "cz",
            "gr", "pt", "ro", "ua", "za", "rs",
        )

        /**
         * A top-level domain, typed as one: auto-caps' "Ai" counts, a deliberate "AI" or
         * "UK" is an acronym starting a sentence.
         */
        fun isTopLevelDomain(word: String): Boolean =
            word.lowercase() in TOP_LEVEL_DOMAINS && word.drop(1).none { it.isUpperCase() }

        /** "https://…", "www.…", "name@host…": text where every mark belongs to the address. */
        fun isAddress(run: String): Boolean {
            val r = run.lowercase()
            return "://" in r || r == "www" || r.startsWith("www.") || r.indexOf('@') > 0
        }

        fun isWordChar(c: Char, inWord: Boolean): Boolean =
            c.isLetter() || c.isDigit() || (inWord && (c == '\'' || c == '’'))

        fun previousWordIn(before: String): String? {
            var end = before.length
            while (end > 0 && before[end - 1] == ' ') end--
            if (end == 0 || !isWordChar(before[end - 1], true)) return null
            var start = end
            while (start > 0 && isWordChar(before[start - 1], true)) start--
            if (start == end) return null
            return before.substring(start, end)
        }

        /** How much a word-delete removes: trailing spaces, then a word, or else a run of symbols. */
        fun wordDeleteLength(before: String): Int {
            var i = before.length
            while (i > 0 && before[i - 1].isWhitespace()) i--
            if (i > 0 && isWordChar(before[i - 1], true)) {
                while (i > 0 && isWordChar(before[i - 1], true)) i--
            } else {
                while (i > 0 && !before[i - 1].isWhitespace() && !isWordChar(before[i - 1], true)) i--
            }
            return before.length - i
        }

        private fun endsWithWordThenSpace(s: String): Boolean =
            s.length == 2 && s[1] == ' ' && (s[0].isLetterOrDigit())
    }
}

package com.keyx.app

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.keyx.app.ime.FieldPolicy
import com.keyx.app.ime.InputEngine
import com.keyx.app.ime.Shift
import com.keyx.app.predict.LearnedModel
import com.keyx.app.predict.Suggester
import com.keyx.app.predict.Suggestion
import com.keyx.app.predict.Touch
import com.keyx.app.layout.KeyType
import com.keyx.app.ime.SpaceEdge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class InputEngineTest {
    private lateinit var learned: LearnedModel
    private lateinit var ed: FakeEditor
    private lateinit var engine: InputEngine

    private val chat = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES

    @Before
    fun setUp() {
        learned = LearnedModel()
        ed = FakeEditor()
        engine = InputEngine(learned)
        engine.editor = ed
        engine.suggester = TestData.suggester(learned = learned)
        engine.startInput(FieldPolicy.from(chat, 0))
    }

    private fun type(s: String) = s.forEach { c ->
        when (c) {
            ' ' -> engine.onSpace()
            else -> engine.onText(c.toString())
        }
    }

    @Test
    fun theWordGridFillsWithWholeWordsAndPickingOneTypesIt() {
        engine.wordGrid = true
        fun words() = (engine.strip.all + engine.strip.extra).map { it.text.lowercase() }
        assertTrue("next-word grid: ${words()}", words().size >= 15)
        assertEquals("no word twice: ${words()}", words().size, words().toSet().size)
        type("th")
        assertTrue("completion grid: ${words()}", words().size >= 12)
        val pick = engine.strip.extra.first { it.text.length > 2 }
        engine.onPick(pick)
        assertEquals(pick.text.replaceFirstChar { it.uppercase() } + " ", ed.toString())
        assertTrue("predicts again after a pick: ${words()}", words().size >= 15)
        engine.wordGrid = false
        assertEquals(Suggester.EXTRA, engine.strip.extra.size)
    }

    @Test
    fun startOfFieldIsCapitalizedAndShiftReleasesAfterOneLetter() {
        assertEquals(Shift.ONCE, engine.shift)
        type("hi there")
        assertEquals("Hi there", ed.toString())
    }

    @Test
    fun spaceAutocorrectsAndBackspaceRevertsAndKeepsIt() {
        type("so helo ")
        assertEquals("So hello ", ed.toString())
        engine.onBackspace()
        assertEquals("So helo", ed.toString())
        assertEquals("helo", ed.composing)
        engine.onSpace()
        assertEquals("So helo ", ed.toString())
        // Reverting a correction teaches the word: next time it stays.
        type("helo ")
        assertEquals("So helo helo ", ed.toString())
    }

    @Test
    fun lowercaseIBecomesI() {
        type("so i ")
        assertEquals("So I ", ed.toString())
    }

    @Test
    fun missingApostropheIsRestored() {
        type("so dont ")
        assertEquals("So don't ", ed.toString())
    }

    @Test
    fun knownBareSpellingGetsItsApostrophe() {
        type("hows it going ")
        assertEquals("How's it going ", ed.toString())
    }

    @Test
    fun punctuationSwapsWithTheAutoSpace() {
        type("hi ")
        engine.onText(".")
        assertEquals("Hi. ", ed.toString())
        assertEquals(Shift.ONCE, engine.shift)
    }

    @Test
    fun punctuationBringsItsOwnSpace() {
        type("hi,there.ok")
        assertEquals("Hi, there. Ok", ed.toString())
    }

    @Test
    fun aSpaceAfterAutoSpacedPunctuationIsNotDoubled() {
        type("hi, there. ok")
        assertEquals("Hi, there. Ok", ed.toString())
    }

    @Test
    fun digitsCloseUpNumbers() {
        type("pi 3.14 and 1,000 at 10:30")
        assertEquals("Pi 3.14 and 1,000 at 10:30", ed.toString())
    }

    @Test
    fun marksRunTogether() {
        type("what?!")
        assertEquals("What?! ", ed.toString())
        type("wait...")
        assertEquals("What?! Wait... ", ed.toString())
    }

    @Test
    fun closingBracketClosesUpAgainstTheMark() {
        type("(see above.)")
        assertEquals("(see above.) ", ed.toString())
    }

    @Test
    fun facesKeepTheirSpaceFromTheWord() {
        type("yes :) so ;) no :( well :/")
        assertEquals("Yes :) so ;) no :( well :/ ", ed.toString())
    }

    @Test
    fun chatWordsAreNotCorrected() {
        type("lol :) idk hmm btw omg haha ")
        assertEquals("Lol :) idk hmm btw omg haha ", ed.toString())
    }

    @Test
    fun aFaceTypedAgainstTheWordStaysThere() {
        type("yes:) no:(")
        assertEquals("Yes:) no:( ", ed.toString())
    }

    @Test
    fun aColonThenABracketAfterItsSpaceIsNotAFace() {
        type("note: (see above) and https://x")
        assertEquals("Note: (see above) and https://x", ed.toString())
    }

    @Test
    fun enterDropsTheTrailingAutoSpace() {
        type("hi.")
        engine.onEnter()
        assertEquals("Hi.\n", ed.toString())
    }

    @Test
    fun machineFieldsGetNoSpaceAfterPunctuation() {
        engine.startInput(FieldPolicy.from(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, 0))
        type("example.com")
        assertEquals("example.com", ed.toString())
    }

    @Test
    fun spaceAfterPunctuationCanBeTurnedOff() {
        engine.options = engine.options.copy(spaceAfterPunctuation = false)
        type("hi,there")
        assertEquals("Hi,there", ed.toString())
    }

    @Test
    fun doubleSpaceIsAPeriod() {
        type("hi  ")
        assertEquals("Hi. ", ed.toString())
    }

    @Test
    fun passwordFieldsLearnNothingAndCorrectNothing() {
        engine.startInput(FieldPolicy.from(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0))
        type("helo secretword ")
        assertEquals("helo secretword ", ed.toString())
        assertTrue(learned.isEmpty)
        assertEquals(emptyList<Suggestion>(), engine.strip.all)
    }

    @Test
    fun incognitoFieldsSuggestButLearnNothing() {
        engine.startInput(FieldPolicy.from(chat, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
        type("so helo ")
        assertEquals("So hello ", ed.toString())
        assertTrue(learned.isEmpty)
    }

    @Test
    fun ordinaryTypingIsLearnedAsWordsAndPairs() {
        type("good morning ")
        assertEquals(1, learned.count("en", "morning"))
        assertEquals(1, learned.pair("en", "good", "morning"))
        type("good ")
        assertEquals("morning", engine.strip.center?.text)
    }

    @Test
    fun swipedWordsGetSpacesAndBackspaceRemovesTheWholeWord() {
        engine.onGesture(listOf("hello", "hells"))
        engine.onGesture(listOf("world"))
        assertEquals("Hello world", ed.toString())
        engine.onBackspace()
        assertEquals("Hello ", ed.toString())
        engine.onGesture(listOf("there"))
        engine.onText(".")
        assertEquals("Hello there. ", ed.toString())
        engine.onGesture(listOf("bye"))
        assertEquals("Hello there. Bye", ed.toString())
    }

    @Test
    fun pickingASwipeAlternativeReplacesTheSwipedWord() {
        engine.onGesture(listOf("hello", "hells", "jello"))
        engine.onPick(engine.strip.left!!)
        assertEquals("Hells ", ed.toString())
    }

    @Test
    fun deleteWordTakesTheWordAndTrailingSpaces() {
        type("one two ")
        engine.onDeleteWord()
        assertEquals("One ", ed.toString())
    }

    @Test
    fun backspaceIntoAWordResumesComposingIt() {
        type("one two ")
        engine.onBackspace()
        assertEquals("two", ed.composing)
        engine.onBackspace()
        assertEquals("One tw", ed.toString())
    }

    /** Erase "boating" to "boa", type "ring": the word is "boaring", not "ring". */
    @Test
    fun typingOnAfterErasingPartOfAWordExtendsThatWord() {
        type("so boating ")
        repeat(5) { engine.onBackspace() }
        assertEquals("So boa", ed.toString())
        type("ring")
        assertEquals("So boaring", ed.toString())
        assertEquals("boaring", ed.composing)
        assertEquals("boaring", engine.composingText)
    }

    /**
     * On a phone the field reports edits late, and a late report reads as the user
     * moving the cursor — which drops the resumed word. Typing on must still extend it.
     */
    @Test
    fun aLateCursorReportDoesNotSplitTheWord() {
        type("so boating ")
        engine.onBackspace()
        engine.onCursorMoved()
        repeat(4) { engine.onBackspace(); engine.onCursorMoved() }
        assertEquals("So boa", ed.toString())
        assertEquals("", engine.composingText)
        type("ring")
        assertEquals("boaring", ed.composing)
        val strip = engine.strip.all.map { it.text.lowercase() }
        assertTrue("strip $strip knows only the new letters", strip.none { it in setOf("ring", "rang", "rung") })
    }

    @Test
    fun typingAfterTappingToTheEndOfAWordExtendsIt() {
        type("so boat ")
        engine.onBackspace()
        engine.onCursorMoved()
        type("s")
        assertEquals("boats", ed.composing)
    }

    @Test
    fun typingIntoTheMiddleOfAWordDoesNotSwallowIt() {
        type("so boat")
        engine.onCursorMoved()
        ed.cursor -= 2
        type("x")
        assertEquals("So boxat", ed.toString())
        assertEquals("x", ed.composing)
    }

    @Test
    fun tappingAPredictionCommitsItWithASpace() {
        type("hi ")
        val p = engine.strip.center!!
        assertEquals(Suggestion.Kind.PREDICTION, p.kind)
        engine.onPick(p)
        assertEquals("Hi ${p.text} ", ed.toString())
    }

    @Test
    fun anEmojiPickedWhileTypingReplacesTheWord() {
        type("so pizza")
        val e = engine.strip.right!!
        assertEquals(Suggestion.Kind.EMOJI, e.kind)
        engine.onPick(e)
        assertEquals("So 🍕 ", ed.toString())
    }

    @Test
    fun aPartWordOffersItsCompletionsEmoji() {
        type("so pizz")
        val e = engine.strip.right!!
        assertEquals("strip: ${engine.strip}", Suggestion.Kind.EMOJI, e.kind)
        engine.onPick(e)
        assertEquals("So 🍕 ", ed.toString())
    }

    @Test
    fun anEmojiPredictedAfterTheWordFollowsIt() {
        type("pizza ")
        val e = engine.strip.right!!
        assertEquals(Suggestion.Kind.EMOJI, e.kind)
        engine.onPick(e)
        assertEquals("Pizza 🍕 ", ed.toString())
    }

    @Test
    fun shiftThenALetterMidWordTypesCamelCase() {
        type("so camel")
        engine.onShift(false)
        type("case")
        assertEquals("camelCase", ed.composing)
        engine.onSpace()
        assertEquals("So camelCase ", ed.toString())
        type("my")
        engine.onShift(false)
        type("var")
        engine.onShift(false)
        type("name ")
        assertEquals("So camelCase myVarName ", ed.toString())
    }

    @Test
    fun tappingTheTypedWordTeachesIt() {
        type("so keyx")
        val typed = engine.strip.left!!
        assertEquals(Suggestion.Kind.TYPED, typed.kind)
        engine.onPick(typed)
        type("keyx ")
        assertEquals("So keyx keyx ", ed.toString())
    }

    @Test
    fun enterRunsTheFieldActionOrInsertsANewline() {
        engine.startInput(FieldPolicy.from(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEND))
        type("hi")
        engine.onEnter()
        assertEquals(listOf(EditorInfo.IME_ACTION_SEND), ed.actions)
        engine.startInput(FieldPolicy.from(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_SEND))
        engine.onEnter()
        assertTrue(ed.toString().endsWith("\n"))
    }

    @Test
    fun capsLockHoldsAndDoubleTapLocks() {
        engine.onShift(doubleTap = false) // auto ONCE -> OFF
        assertEquals(Shift.OFF, engine.shift)
        engine.onShift(doubleTap = false)
        engine.onShift(doubleTap = true)
        assertEquals(Shift.LOCKED, engine.shift)
        type("abc")
        assertEquals("ABC", ed.toString())
    }

    @Test
    fun doubleTapAtTheStartOfASentenceLocksCaps() {
        // Auto-caps had shift on: the double-tap's first tap turned it off, the second locks.
        engine.onShift(doubleTap = false)
        engine.onShift(doubleTap = true)
        assertEquals(Shift.LOCKED, engine.shift)
        type("hello world ")
        assertEquals("HELLO WORLD ", ed.toString())
    }

    @Test
    fun doubleTapMidWordLocksCapsAndCapitalizesTheWord() {
        type("so h")
        engine.onShift(doubleTap = false)
        engine.onShift(doubleTap = true)
        assertEquals(Shift.LOCKED, engine.shift)
        assertEquals("H", ed.composing)
        type("ello there ")
        assertEquals("So HELLO THERE ", ed.toString())
        engine.onShift(false)
        assertEquals(Shift.OFF, engine.shift)
    }

    @Test
    fun aWordInCapsLockSurvivesSpaceAndPunctuation() {
        type("so ")
        engine.onShift(false); engine.onShift(true)
        type("stop it. now ")
        assertEquals("So STOP IT. NOW ", ed.toString())
    }

    @Test
    fun shiftOnATypedWordCyclesItsCase() {
        type("so hello")
        engine.onShift(false)
        assertEquals("So HELLO", ed.toString())
        assertEquals("HELLO", engine.strip.center?.text)
        engine.onShift(false)
        assertEquals("So hello", ed.toString())
        engine.onShift(false)
        assertEquals("So Hello", ed.toString())
        engine.onShift(false)
        assertEquals("So HELLO", ed.toString())
        assertEquals(Shift.OFF, engine.shift)
        engine.onSpace()
        assertEquals("So HELLO ", ed.toString())
    }

    @Test
    fun shiftSkipsACaseTheWordAlreadyHas() {
        engine.onShift(false); engine.onShift(false); engine.onShift(true)
        type("NASA")
        engine.onShift(false) // releases caps lock, the word stays
        assertEquals(Shift.OFF, engine.shift)
        assertEquals("NASA", ed.composing)
        engine.onShift(false) // already ALL CAPS: straight to lowercase
        assertEquals("nasa", ed.composing)
        engine.onShift(false) // Nasa
        type("x")
        // Two presses picked a case; the letter is typed as it is.
        assertEquals("Nasax", ed.composing)
        engine.onShift(false)
        // A word typed on is a new word: the cycle starts over at ALL CAPS.
        assertEquals("NASAX", ed.composing)
    }

    @Test
    fun aCasePickedWithShiftIsNotAutocorrected() {
        type("so i")
        engine.onShift(false) // I
        engine.onShift(false) // i, on purpose
        assertEquals("i", engine.strip.center?.text)
        engine.onSpace()
        assertEquals("So i ", ed.toString())
        // The spelling is still fixed.
        type("helo")
        repeat(3) { engine.onShift(false) }
        engine.onSpace()
        assertEquals("So i Hello ", ed.toString())
    }

    @Test
    fun acronymsInCapsAreLeftAlone() {
        engine.onShift(false); engine.onShift(false); engine.onShift(true)
        type("NASDQ ")
        assertEquals("NASDQ ", ed.toString())
    }

    @Test
    fun domainNamesCloseBackUp() {
        type("try dry.ai and trelliscards.com today")
        assertEquals("Try dry.ai and trelliscards.com today", ed.toString())
    }

    @Test
    fun countryDomainsChainAndASentenceEndAfterADomainStillSpaces() {
        type("see bbc.co.uk.then")
        assertEquals("See bbc.co.uk. Then", ed.toString())
    }

    @Test
    fun sentencesStillGetTheirSpace() {
        type("it works.is it fine.ok")
        assertEquals("It works. Is it fine. Ok", ed.toString())
    }

    @Test
    fun anAcronymTypedInCapsStartsASentence() {
        type("i like it.")
        engine.onShift(false); engine.onShift(false); engine.onShift(true)
        type("AI")
        engine.onShift(false)
        type(" rocks")
        assertEquals("I like it. AI rocks", ed.toString())
    }

    @Test
    fun aHabitSpaceAfterTheDotKeepsTheSentence() {
        type("the end. co")
        assertEquals("The end. Co", ed.toString())
    }

    @Test
    fun protocolsAndWwwAddressesTypeAsTyped() {
        type("go to https://keyx.example/a,b and www.example.org")
        assertEquals("Go to https://keyx.example/a,b and www.example.org", ed.toString())
    }

    @Test
    fun emailAddressesTypeAsTyped() {
        type("mail bob@mail.example.com")
        assertEquals("Mail bob@mail.example.com", ed.toString())
    }

    @Test
    fun removedSuggestionStaysGoneUntilTaught() {
        type("so keyxx")
        engine.onPick(engine.strip.all.first { it.kind == Suggestion.Kind.TYPED })
        type("keyx")
        assertEquals(Suggester.KNOWN_AFTER, learned.count("en", "keyxx"))
        engine.onRemoveSuggestion("keyxx")
        assertTrue(engine.strip.all.none { it.text.equals("keyxx", true) })
        assertEquals(0, learned.count("en", "keyxx"))
        // Typing it again doesn't bring it back...
        engine.onCursorMoved()
        type(" keyxx keyx")
        assertTrue(engine.strip.all.none { it.text.equals("keyxx", true) })
        // ...tapping it as typed does.
        type("x")
        engine.onPick(engine.strip.all.first { it.kind == Suggestion.Kind.TYPED })
        assertTrue(!learned.isBlocked("en", "keyxx"))
    }

    @Test
    fun removedDictionaryWordIsNotPredictedOrAutocorrectedTo() {
        type("hel")
        val word = engine.strip.all.first { it.kind != Suggestion.Kind.TYPED && it.kind != Suggestion.Kind.EMOJI }.text
        engine.onRemoveSuggestion(word)
        assertTrue(engine.strip.all.none { it.text.equals(word, true) })
        assertTrue(LearnedModel.fromJson(learned.toJson()).isBlocked("en", word))
    }

    @Test
    fun aSpaceSlipCommitsTwoWordsAndLearnsBoth() {
        for (c in "thisnis") engine.onText(c.toString(), Touch(0f, if (c == 'n') 0.4f else 0f))
        engine.onSpace()
        assertEquals("This is ", ed.toString())
        assertEquals(1, learned.count("en", "is"))
        assertEquals(0, learned.count("en", "This is"))
        // Backspace puts it back as typed, as any correction.
        engine.onBackspace()
        assertEquals("Thisnis", ed.toString())
    }

    @Test
    fun tagsAndDomainsAreNotSplit() {
        type("see #ofthe ")
        assertEquals("See #ofthe ", ed.toString())
        ed = FakeEditor()
        engine.editor = ed
        engine.startInput(FieldPolicy.from(chat, 0))
        type("ofthe.com ")
        assertTrue(ed.toString(), ed.toString().startsWith("Ofthe"))
    }

    @Test
    fun theSpaceBarReachesJustPastItsEnds() {
        assertTrue(SpaceEdge.claims(KeyType.PERIOD, 0.05f))
        assertTrue(SpaceEdge.claims(KeyType.COMMA, 0.1f))
        assertTrue(!SpaceEdge.claims(KeyType.PERIOD, 0.2f))
        assertTrue(!SpaceEdge.claims(KeyType.ENTER, 0.05f))
    }

    @Test
    fun touchesReachTheSuggester() {
        engine.onText("r", Touch(0.45f, 0f))
        engine.onText("g", Touch(0.45f, 0f))
        engine.onText("e", Touch(0f, 0f))
        engine.onSpace()
        assertEquals("The ", ed.toString())
    }

    @Test
    fun aStraySpaceInsideAWordIsTakenOutAndBackspacePutsItBack() {
        type("i hav e ")
        assertEquals("I have ", ed.toString())
        assertEquals(0, learned.count("en", "e"))
        assertEquals(1, learned.count("en", "have"))
        engine.onBackspace()
        assertTrue(ed.toString(), ed.toString().endsWith(" e"))
        engine.onSpace()
        assertTrue("not joined again: $ed", ed.toString().endsWith(" e "))
    }

    @Test
    fun tappingTheRejoinedWordInTheStripWritesItOnce() {
        type("i hav e")
        val pick = engine.strip.center!!
        assertEquals("have", pick.text)
        engine.onPick(pick)
        assertEquals("I have ", ed.toString())
    }

    @Test
    fun aimIsLearnedFromWordsThatStandAndNotFromOnesTakenBack() {
        fun low(w: String) = w.forEach { engine.onText(it.toString(), Touch(0.1f, 0.2f, zone = 2)) }
        low("hello"); engine.onSpace()
        assertEquals("not until the next word", 0, learned.aim.samples)
        low("there"); engine.onSpace()
        assertEquals(5, learned.aim.samples)
        engine.onBackspace()
        low("x"); engine.onSpace()
        assertEquals("the erased-into word taught nothing", 5, learned.aim.samples)
        assertEquals(0.2f, learned.aim.average().dy, 0.01f)
    }

    @Test
    fun passwordAndIncognitoFieldsTeachNoAim() {
        engine.startInput(FieldPolicy.from(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0))
        for (w in listOf("hello", "there", "again")) {
            w.forEach { engine.onText(it.toString(), Touch(0.1f, 0.2f, zone = 2)) }
            engine.onSpace()
        }
        engine.onEnter()
        assertEquals(0, learned.aim.samples)
    }
}

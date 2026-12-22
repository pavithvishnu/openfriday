package app.openfriday.assistant

import app.openfriday.assistant.PhoneCommand.Dir
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneCommandTest {
    private fun p(t: String) = PhoneCommand.parse(t)

    @Test fun scrolling() {
        assertEquals(PhoneCommand.Scroll(Dir.DOWN), p("scroll down"))
        assertEquals(PhoneCommand.Scroll(Dir.DOWN), p("Scroll down please."))
        assertEquals(PhoneCommand.Scroll(Dir.DOWN, 2), p("scroll down twice"))
        assertEquals(PhoneCommand.Scroll(Dir.UP), p("go up"))
        assertEquals(PhoneCommand.Scroll(Dir.DOWN), p("show me more"))
        assertEquals(PhoneCommand.Scroll(Dir.LEFT), p("swipe left"))
    }

    @Test fun systemActions() {
        assertEquals(PhoneCommand.Back, p("go back"))
        assertEquals(PhoneCommand.Home, p("go home"))
        assertEquals(PhoneCommand.Home, p("close the app"))
        assertEquals(PhoneCommand.Notifications, p("show notifications"))
        assertEquals(PhoneCommand.ReadScreen, p("what's on the screen"))
    }

    @Test fun tapping() {
        assertEquals(PhoneCommand.Tap(null, 1), p("tap the first result"))
        assertEquals(PhoneCommand.Tap(null, 2), p("play the second video"))
        assertEquals(PhoneCommand.Tap(null, -1), p("open the last one"))
        assertEquals(PhoneCommand.Tap("subscribe"), p("tap subscribe"))
        assertEquals(PhoneCommand.Tap("sign in"), p("click on the sign in button"))
    }

    @Test fun searchTypeOpen() {
        assertEquals(PhoneCommand.Search("lofi", "youtube"), p("open youtube and search lofi"))
        assertEquals(PhoneCommand.Search("spider-man", "chrome"), p("Open Chrome and search for Spider-Man"))
        assertEquals(PhoneCommand.Search("spider-man trailer", null), p("search spider-man trailer"))
        assertEquals(PhoneCommand.Type("hello there"), p("type hello there"))
        assertEquals(PhoneCommand.OpenApp("whatsapp"), p("open whatsapp"))
    }

    @Test fun sequences() {
        assertEquals(listOf(PhoneCommand.OpenApp("settings"), PhoneCommand.Scroll(Dir.DOWN)), PhoneCommand.parseAll("open settings and scroll down"))
        assertEquals(listOf(PhoneCommand.Scroll(Dir.DOWN), PhoneCommand.Tap(null, 1)), PhoneCommand.parseAll("scroll down then tap the first result"))
    }

    @Test fun goalsGoToTheAi() {
        assertNull(PhoneCommand.parseAll("book an uber home"))
        assertNull(PhoneCommand.parseAll("send mom the photo I took yesterday on whatsapp"))
        assertNull(PhoneCommand.parseAll("order my usual from swiggy"))
    }

    @org.junit.Test fun goHomeIsAnOnScreenCommandNotASmartHomeScene() {
        val c = PhoneCommand.parse("go home")
        assertEquals(PhoneCommand.Home, c)
        org.junit.Assert.assertTrue(PhoneCommand.onScreen(c!!))
    }

    @Test fun virtualMouse() {
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.SHOW), PhoneCommand.parse("show the mouse"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.SHOW), PhoneCommand.parse("turn on virtual mouse"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.HIDE), PhoneCommand.parse("mouse off"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.HIDE), PhoneCommand.parse("Mouse of"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.HIDE), PhoneCommand.parse("hide the cursor"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.HIDE), PhoneCommand.parse("turn of mouse"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.MOVE, Dir.LEFT, 1), PhoneCommand.parse("move the cursor left a little"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.MOVE, Dir.DOWN, 3), PhoneCommand.parse("mouse down a lot"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.CENTER), PhoneCommand.parse("pointer to the middle"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.CLICK), PhoneCommand.parse("click"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.CLICK), PhoneCommand.parse("tap here"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.DOUBLE), PhoneCommand.parse("double tap"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.LONG), PhoneCommand.parse("long press"))
        val nudge = PhoneCommand.parse("move left") as PhoneCommand.Scroll
        org.junit.Assert.assertTrue(nudge.moveWords)
        org.junit.Assert.assertFalse((PhoneCommand.parse("scroll down") as PhoneCommand.Scroll).moveWords)
        assertEquals(PhoneCommand.Tap("subscribe"), PhoneCommand.parse("tap subscribe"))
    }

    @Test fun joyrideActions() {
        assertEquals(PhoneCommand.LongPress("photo"), p("long press the photo"))
        assertEquals(PhoneCommand.LongPress(null, 2), p("hold the second message"))
        assertEquals(PhoneCommand.LongPress("send"), p("press and hold the send button"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.LONG), p("long press"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.LONG), p("hold it"))
        assertEquals(PhoneCommand.Drag("song", "top"), p("drag the song to the top"))
        assertEquals(PhoneCommand.Drag("photos", "trash"), p("swipe from photos to trash"))
        assertEquals(PhoneCommand.Pointer(PhoneCommand.Pointer.Act.CENTER), p("move the mouse to the middle"))
        assertEquals(PhoneCommand.Edit(PhoneCommand.Edit.Op.SELECT_ALL), p("select all"))
        assertEquals(PhoneCommand.Edit(PhoneCommand.Edit.Op.COPY), p("copy"))
        assertEquals(PhoneCommand.Edit(PhoneCommand.Edit.Op.COPY, all = true), p("copy all"))
        assertEquals(PhoneCommand.Edit(PhoneCommand.Edit.Op.CUT), p("cut that"))
        assertEquals(PhoneCommand.Edit(PhoneCommand.Edit.Op.PASTE), p("paste it here".replace(" here", "")))
        assertEquals(PhoneCommand.Edit(PhoneCommand.Edit.Op.PASTE), p("paste"))
        assertEquals(PhoneCommand.Edit(PhoneCommand.Edit.Op.CLEAR), p("clear the search box"))
        assertEquals(listOf(PhoneCommand.Edit(PhoneCommand.Edit.Op.SELECT_ALL), PhoneCommand.Edit(PhoneCommand.Edit.Op.COPY)), PhoneCommand.parseAll("select all and copy"))
        assertEquals(PhoneCommand.Scroll(Dir.LEFT), p("swipe left"))
    }
}

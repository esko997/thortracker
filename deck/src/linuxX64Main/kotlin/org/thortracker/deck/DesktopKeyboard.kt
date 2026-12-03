@file:OptIn(ExperimentalForeignApi::class)
package org.thortracker.deck

import kotlinx.cinterop.ExperimentalForeignApi
import org.thortracker.editor.Action
import org.thortracker.editor.ViewKind
import org.thortracker.input.Control
import org.thortracker.input.Keys
import sdl3.*

/**
 * Classic PC tracker keyboard mapping (FastTracker II / MilkyTracker / Furnace conventions) for the SDL3
 * desktop Linux builds (`:deck` x86_64 and `:linux-arm64` aarch64). Compiled only on desktop SDL3 targets;
 * Android (`:app`) and Trimui Brick (`:brick`) never compile or load this file.
 *
 * Physical gamepads stay active alongside the keyboard at all times. Users can toggle back to gamepad-emulated
 * keyboard keys (`Z`/`X`/`A`/`S`) from the main menu.
 */
internal object DesktopKeyboard {
    /** Classic FT2/Furnace edit gate: OFF by default so stray keys audition without overwriting the song. */
    var editMode: Boolean = false
        private set

    private var heldNoteKey: UInt? = null
    private var auditionKey: UInt? = null
    private var editViaSpace = false
    private var editViaShift = false
    private var editViaAlt = false
    private var markViaShift = false

    /** Clears held keyboard states on focus loss, view change, menu open, or keyboard-mode toggle. */
    fun reset(app: DeckApp) {
        if (heldNoteKey != null) { heldNoteKey = null; app.pane.releaseAuditionNote() }
        if (auditionKey != null) { auditionKey = null; app.pane.release(Action.AUDITION) }
        if (editViaSpace) { editViaSpace = false; app.pane.release(Action.EDIT) }
        if (editViaShift) { editViaShift = false; app.pane.release(Action.EDIT) }
        if (editViaAlt) { editViaAlt = false; app.pane.release(Action.EDIT) }
        if (markViaShift) { markViaShift = false; app.pane.release(Action.MARK) }
    }

    fun handleKey(key: UInt, mod: UInt, down: Boolean, repeat: Boolean, app: DeckApp) {
        if (!down) {
            handleKeyUp(key, app)
            return
        }
        if ((mod and SDL_KMOD_GUI.toUInt()) != 0u) return

        val ctrl = (mod and SDL_KMOD_CTRL.toUInt()) != 0u
        val shift = (mod and SDL_KMOD_SHIFT.toUInt()) != 0u
        val alt = (mod and SDL_KMOD_ALT.toUInt()) != 0u

        // Fullscreen toggle works everywhere, including over popups.
        if (!repeat && (key == SDLK_F11 || (alt && !ctrl && (key == SDLK_RETURN || key == SDLK_KP_ENTER)))) {
            app.toggleFullscreen()
            return
        }

        if (app.popups.isOpen) {
            handlePopupKey(key, shift, down = true, repeat = repeat, app = app)
            return
        }

        // Global non-repeating function & menu keys.
        if (!repeat && !ctrl && !alt) {
            when (key) {
                SDLK_F1 -> { reset(app); app.openMenu(); return }
                SDLK_F2 -> { reset(app); app.showView(ViewKind.PATTERN); return }
                SDLK_F3 -> { reset(app); app.showView(ViewKind.SONG); return }
                SDLK_F4 -> { reset(app); app.showView(ViewKind.INSTRUMENT); return }
                SDLK_F5 -> {
                    reset(app)
                    val target = if (ViewKind.STUDIO_STRIP in app.session.song.system.views) ViewKind.STUDIO_STRIP else ViewKind.WAVE
                    app.showView(target)
                    return
                }
                SDLK_F6 -> { reset(app); app.showView(ViewKind.KEYBOARD); return }
                SDLK_F7 -> { reset(app); app.showView(ViewKind.SKETCH); return }
                SDLK_F8 -> { reset(app); app.showView(ViewKind.HELP); return }
                SDLK_F9 -> { reset(app); app.openViewsMenu(); return }
                SDLK_ESCAPE -> {
                    val st = app.pane.state
                    when {
                        st.scalePanel -> app.pane.press(Action.SCALE)
                        st.mark -> { app.pane.press(Action.MARK); app.pane.release(Action.MARK) }
                        else -> { reset(app); app.openMenu() }
                    }
                    return
                }
            }
        }

        // Transport: Enter plays/stops; Shift+Enter / Ctrl+Enter plays from cursor.
        if (!repeat && !alt && (key == SDLK_RETURN || key == SDLK_KP_ENTER)) {
            if (app.pane.state.scalePanel) {
                app.pane.press(Action.EDIT)
                app.pane.release(Action.EDIT)
            } else {
                app.togglePlay(fromCursor = shift || ctrl)
            }
            return
        }

        // Ctrl shortcuts (global + pattern navigation/editing).
        if (ctrl && !alt) {
            if (handleCtrlKey(key, shift, repeat, app)) return
        }

        // Pattern scale / length / columns overlay panel.
        if (app.pane.state.scalePanel) {
            handleScalePanelKey(key, shift, repeat, app)
            return
        }

        val kind = app.pane.state.kind
        if (kind == ViewKind.PATTERN || kind == ViewKind.KEYBOARD) {
            handlePatternOrKeyboardKey(key, kind, ctrl, shift, alt, repeat, app)
        } else {
            handleOtherViewKey(key, kind, ctrl, shift, alt, repeat, app)
        }
    }

    private fun handleKeyUp(key: UInt, app: DeckApp) {
        if (key == heldNoteKey) {
            heldNoteKey = null
            app.pane.releaseAuditionNote()
            return
        }
        if (key == auditionKey) {
            auditionKey = null
            app.pane.release(Action.AUDITION)
            return
        }
        if (key == SDLK_SPACE && editViaSpace) {
            editViaSpace = false
            app.pane.release(Action.EDIT)
            return
        }
        if (key == SDLK_LSHIFT || key == SDLK_RSHIFT) {
            if (markViaShift) { markViaShift = false; app.pane.release(Action.MARK) }
            if (editViaShift) { editViaShift = false; app.pane.release(Action.EDIT) }
            return
        }
        if (key == SDLK_LALT || key == SDLK_RALT) {
            if (editViaAlt) { editViaAlt = false; app.pane.release(Action.EDIT) }
            return
        }
        if (app.popups.isOpen) {
            handlePopupKey(key, shift = false, down = false, repeat = false, app = app)
        }
    }

    private fun handlePopupKey(key: UInt, shift: Boolean, down: Boolean, repeat: Boolean, app: DeckApp) {
        val code = when (key) {
            SDLK_UP -> Keys.DPAD_UP
            SDLK_DOWN -> Keys.DPAD_DOWN
            SDLK_LEFT -> Keys.DPAD_LEFT
            SDLK_RIGHT -> Keys.DPAD_RIGHT
            SDLK_PAGEUP -> Keys.PAGE_UP
            SDLK_PAGEDOWN -> Keys.PAGE_DOWN
            SDLK_RETURN, SDLK_KP_ENTER -> if (shift) Keys.BUTTON_X else Keys.ENTER
            SDLK_ESCAPE, SDLK_BACKSPACE -> Keys.ESCAPE
            SDLK_DELETE -> Keys.BUTTON_X
            SDLK_F1 -> Keys.MENU
            else -> return
        }
        app.popups.handleKey(code, down, if (repeat) 1 else 0)
    }

    private fun handleCtrlKey(key: UInt, shift: Boolean, repeat: Boolean, app: DeckApp): Boolean {
        when (key) {
            SDLK_Z -> { app.shell.editAction(if (shift) Action.REDO else Action.UNDO); return true }
            SDLK_Y -> { app.shell.editAction(Action.REDO); return true }
            SDLK_UP -> { app.pane.pagePatternRows(-16); return true }
            SDLK_DOWN -> { app.pane.pagePatternRows(16); return true }
            SDLK_LEFT -> { app.pane.stepOrder(-1); return true }
            SDLK_RIGHT -> { app.pane.stepOrder(1); return true }
        }
        if (repeat) return true
        when (key) {
            SDLK_S -> { reset(app); if (shift) app.shell.saveProjectAs() else app.shell.saveProject() }
            SDLK_O -> { reset(app); app.shell.openProject() }
            SDLK_L -> app.toggleLoop()
            SDLK_C -> app.shell.editAction(Action.COPY)
            SDLK_X -> app.shell.editAction(Action.CUT)
            SDLK_V -> app.shell.editAction(Action.PASTE)
            SDLK_D -> app.shell.editAction(Action.DUPLICATE)
            SDLK_B -> { app.pane.press(Action.MARK); app.pane.release(Action.MARK) }
            SDLK_G -> app.pane.press(Action.SCALE)
            SDLK_K -> app.pane.press(Action.TOGGLE_CHANNEL_COLLAPSE)
            SDLK_EQUALS, SDLK_KP_PLUS -> app.runControl(Control.ZOOM_IN)
            SDLK_MINUS, SDLK_KP_MINUS -> app.runControl(Control.ZOOM_OUT)
            SDLK_0 -> app.runControl(Control.ZOOM_RESET)
            SDLK_HOME -> app.pane.jumpPatternChannelEdge(last = false)
            SDLK_END -> app.pane.jumpPatternChannelEdge(last = true)
            SDLK_SPACE -> {
                if (auditionKey == null) {
                    auditionKey = key
                    app.pane.press(Action.AUDITION)
                }
            }
            SDLK_INSERT -> {
                if (app.pane.state.kind != ViewKind.PATTERN || editMode) app.pane.press(Action.INSERT_ROW)
                else jamHint(app)
            }
            SDLK_BACKSPACE -> {
                if (app.pane.state.kind != ViewKind.PATTERN || editMode) app.pane.press(Action.DELETE_ROW)
                else jamHint(app)
            }
            else -> return false
        }
        return true
    }

    private fun handleScalePanelKey(key: UInt, shift: Boolean, repeat: Boolean, app: DeckApp) {
        directionOf(key)?.let { app.pane.press(it); return }
        when (key) {
            SDLK_TAB -> app.pane.press(if (shift) Action.PREV_CHANNEL else Action.NEXT_CHANNEL)
            SDLK_SPACE -> if (!repeat) { app.pane.press(Action.EDIT); app.pane.release(Action.EDIT) }
            SDLK_DELETE, SDLK_BACKSPACE -> if (!repeat) { app.pane.press(Action.CLEAR); app.pane.release(Action.CLEAR) }
            SDLK_A -> if (!repeat && auditionKey == null) { auditionKey = key; app.pane.press(Action.AUDITION) }
        }
    }

    private fun handlePatternOrKeyboardKey(
        key: UInt,
        kind: ViewKind,
        ctrl: Boolean,
        shift: Boolean,
        alt: Boolean,
        repeat: Boolean,
        app: DeckApp,
    ) {
        // Space toggles classic FT2/Furnace Edit vs Jam mode.
        if (key == SDLK_SPACE && !repeat && !ctrl && !alt) {
            editMode = !editMode
            if (kind == ViewKind.KEYBOARD) app.pane.state.entryMode = editMode
            app.session.note(
                if (editMode) "Edit mode ON — keys write notes & hex (Space to jam)"
                else "Jam mode — keys audition only (Space to edit)"
            )
            return
        }

        // Arrows: plain moves, Shift+Arrows selects block in Pattern, Alt+Arrows nudges cell values.
        val dir = directionOf(key)
        if (dir != null && !ctrl) {
            when {
                alt && !shift -> {
                    if (!editViaAlt) { editViaAlt = true; app.pane.press(Action.EDIT) }
                    app.pane.press(dir)
                }
                shift && !alt && kind == ViewKind.PATTERN -> {
                    if (!markViaShift) { markViaShift = true; app.pane.press(Action.MARK) }
                    app.pane.press(dir)
                }
                else -> app.pane.press(dir)
            }
            return
        }

        if (ctrl || alt) return

        // Navigation, octave, step, and row operations.
        when (key) {
            SDLK_TAB -> { app.pane.press(if (shift) Action.PREV_CHANNEL else Action.NEXT_CHANNEL); return }
            SDLK_PAGEUP -> { app.pane.pagePatternRows(-16); return }
            SDLK_PAGEDOWN -> { app.pane.pagePatternRows(16); return }
            SDLK_HOME -> { if (!repeat) app.pane.jumpPatternEdge(bottom = false); return }
            SDLK_END -> { if (!repeat) app.pane.jumpPatternEdge(bottom = true); return }
            SDLK_LEFTBRACKET, SDLK_KP_DIVIDE -> { if (!repeat) app.pane.press(Action.OCTAVE_DOWN); return }
            SDLK_RIGHTBRACKET, SDLK_KP_MULTIPLY -> { if (!repeat) app.pane.press(Action.OCTAVE_UP); return }
            SDLK_MINUS, SDLK_KP_MINUS -> { if (!repeat) app.stepCycle(-1); return }
            SDLK_EQUALS, SDLK_KP_PLUS -> { if (!repeat) app.stepCycle(1); return }
            SDLK_INSERT -> {
                if (!repeat) {
                    if (editMode) app.pane.press(Action.INSERT_ROW) else jamHint(app)
                }
                return
            }
            SDLK_DELETE, SDLK_BACKSPACE -> {
                if (!repeat) {
                    if (!editMode) jamHint(app)
                    else if (shift) app.pane.press(Action.DELETE_ROW)
                    else app.pane.clearPatternCell()
                }
                return
            }
        }

        if (repeat) return

        // Note column (or Keyboard view): QWERTY two-octave piano + Note-Off.
        if (kind == ViewKind.KEYBOARD || app.pane.state.field == 0) {
            if (key == SDLK_1 || key == SDLK_GRAVE) {
                if (editMode) app.pane.enterPatternNoteOff() else jamHint(app)
                return
            }
            pianoSemitone(key)?.let { semi ->
                if (app.pane.enterPatternNote(semi, write = editMode)) heldNoteKey = key
            }
            return
        }

        // Sound, effect type, and effect value columns: direct alphanumeric/hex entry.
        alphanumericChar(key)?.let { ch ->
            if (editMode) app.pane.enterPatternEffectChar(ch) else jamHint(app)
        }
    }

    private fun handleOtherViewKey(
        key: UInt,
        kind: ViewKind,
        ctrl: Boolean,
        shift: Boolean,
        alt: Boolean,
        repeat: Boolean,
        app: DeckApp,
    ) {
        val dir = directionOf(key)
        if (dir != null && !ctrl) {
            when {
                shift && !alt -> {
                    if (!editViaShift) { editViaShift = true; app.pane.press(Action.EDIT) }
                    app.pane.press(dir)
                }
                alt && !shift -> {
                    if (!editViaAlt) { editViaAlt = true; app.pane.press(Action.EDIT) }
                    app.pane.press(dir)
                }
                else -> app.pane.press(dir)
            }
            return
        }

        if (ctrl || alt) return

        when (key) {
            SDLK_TAB -> app.pane.press(if (shift) Action.PREV_CHANNEL else Action.NEXT_CHANNEL)
            SDLK_PAGEUP -> {
                if (kind == ViewKind.HELP) repeat(8) { app.pane.press(Action.UP) }
                else app.pane.press(Action.PREV_CHANNEL)
            }
            SDLK_PAGEDOWN -> {
                if (kind == ViewKind.HELP) repeat(8) { app.pane.press(Action.DOWN) }
                else app.pane.press(Action.NEXT_CHANNEL)
            }
            SDLK_LEFTBRACKET, SDLK_KP_DIVIDE -> if (!repeat) app.pane.press(Action.OCTAVE_DOWN)
            SDLK_RIGHTBRACKET, SDLK_KP_MULTIPLY -> if (!repeat) app.pane.press(Action.OCTAVE_UP)
            SDLK_MINUS, SDLK_KP_MINUS -> {
                app.pane.press(Action.EDIT)
                app.pane.press(Action.LEFT)
                app.pane.release(Action.EDIT)
            }
            SDLK_EQUALS, SDLK_KP_PLUS -> {
                app.pane.press(Action.EDIT)
                app.pane.press(Action.RIGHT)
                app.pane.release(Action.EDIT)
            }
            SDLK_SPACE -> if (!repeat) {
                if (shift) {
                    if (auditionKey == null) { auditionKey = key; app.pane.press(Action.AUDITION) }
                } else if (!editViaSpace) {
                    editViaSpace = true
                    app.pane.press(Action.EDIT)
                }
            }
            SDLK_A -> if (!repeat && !shift && auditionKey == null) {
                auditionKey = key
                app.pane.press(Action.AUDITION)
            }
            SDLK_DELETE, SDLK_BACKSPACE -> if (!repeat) {
                app.pane.press(Action.CLEAR)
                app.pane.release(Action.CLEAR)
            }
            SDLK_INSERT -> if (!repeat) app.pane.press(Action.INSERT_ROW)
        }
    }

    private fun jamHint(app: DeckApp) {
        app.session.note("Jam mode — press Space to enable Edit mode")
    }

    private fun directionOf(key: UInt): Action? = when (key) {
        SDLK_UP -> Action.UP
        SDLK_DOWN -> Action.DOWN
        SDLK_LEFT -> Action.LEFT
        SDLK_RIGHT -> Action.RIGHT
        else -> null
    }

    /** Standard FastTracker II / MilkyTracker / Furnace two-octave QWERTY piano layout. */
    private fun pianoSemitone(key: UInt): Int? = when (key) {
        // Lower octave (C..E+1)
        SDLK_Z -> 0
        SDLK_S -> 1
        SDLK_X -> 2
        SDLK_D -> 3
        SDLK_C -> 4
        SDLK_V -> 5
        SDLK_G -> 6
        SDLK_B -> 7
        SDLK_H -> 8
        SDLK_N -> 9
        SDLK_J -> 10
        SDLK_M -> 11
        SDLK_COMMA -> 12
        SDLK_L -> 13
        SDLK_PERIOD -> 14
        SDLK_SEMICOLON -> 15
        SDLK_SLASH -> 16
        // Upper octave (C+1..E+2)
        SDLK_Q -> 12
        SDLK_2 -> 13
        SDLK_W -> 14
        SDLK_3 -> 15
        SDLK_E -> 16
        SDLK_R -> 17
        SDLK_5 -> 18
        SDLK_T -> 19
        SDLK_6 -> 20
        SDLK_Y -> 21
        SDLK_7 -> 22
        SDLK_U -> 23
        SDLK_I -> 24
        SDLK_9 -> 25
        SDLK_O -> 26
        SDLK_0 -> 27
        SDLK_P -> 28
        else -> null
    }

    private fun alphanumericChar(key: UInt): Char? = when (key) {
        SDLK_0 -> '0'; SDLK_1 -> '1'; SDLK_2 -> '2'; SDLK_3 -> '3'; SDLK_4 -> '4'
        SDLK_5 -> '5'; SDLK_6 -> '6'; SDLK_7 -> '7'; SDLK_8 -> '8'; SDLK_9 -> '9'
        SDLK_A -> 'A'; SDLK_B -> 'B'; SDLK_C -> 'C'; SDLK_D -> 'D'; SDLK_E -> 'E'
        SDLK_F -> 'F'; SDLK_G -> 'G'; SDLK_H -> 'H'; SDLK_I -> 'I'; SDLK_J -> 'J'
        SDLK_K -> 'K'; SDLK_L -> 'L'; SDLK_M -> 'M'; SDLK_N -> 'N'; SDLK_O -> 'O'
        SDLK_P -> 'P'; SDLK_Q -> 'Q'; SDLK_R -> 'R'; SDLK_S -> 'S'; SDLK_T -> 'T'
        SDLK_U -> 'U'; SDLK_V -> 'V'; SDLK_W -> 'W'; SDLK_X -> 'X'; SDLK_Y -> 'Y'
        SDLK_Z -> 'Z'
        else -> null
    }
}

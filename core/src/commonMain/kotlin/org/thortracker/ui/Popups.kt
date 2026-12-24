package org.thortracker.ui

import org.thortracker.input.Keys

/**
 * One row of an in-app popup. A null [action] dismisses the popup (back one level). [value] is shown as a
 * right-hand column (e.g. a key binding). A [heading] row only labels the rows below it and is never selected.
 * [note] is a quiet word after the label (the view that is showing now). [alternate] is the row's second choice,
 * made with X ([Popups.chooseAlternate]), and [other] the chord that makes it, shown in a menu with [PopupShortcuts].
 */
class PopupItem(
    val label: String?,
    val tone: Tone = Tone.PLAIN,
    val value: String? = null,
    val heading: Boolean = false,
    val note: String? = null,
    val other: String? = null,
    val alternate: (() -> Unit)? = null,
    /** A second line for finger-sized rows, such as a shortcut or the current destination. */
    val touchHint: String? = null,
    val action: (() -> Unit)? = null,
) {
    enum class Tone { PLAIN, PRIMARY, DANGER }

    /** The label as a look without a place for [note] shows it: "Pattern (showing)". */
    val labelWithNote: String? = if (note == null || label == null) label else "$label (${note.lowercase()})"

    /** The value as a look without a column for [other] shows it: "R2+B / L2+R2+B". */
    val valueAndOther: String? = if (other == null) value else if (value == null) other else "$value / $other"

    companion object {
        /** The leaving row: "Back" when a parent popup is underneath, otherwise "Cancel". */
        fun dismiss() = PopupItem(null)

        fun heading(text: String) = PopupItem(text, heading = true)
    }
}

/** An editable single-line value shown above the items; [value] tracks the field. */
class PopupText(initial: String, val maxLength: Int) {
    var value: String = initial
}

/**
 * A menu whose rows are also reached by chords (the Views menu): each row's [PopupItem.value] is the chord that does
 * what choosing it does, and its [PopupItem.other] the chord of its [PopupItem.alternate]. The Cartridge look sets
 * them as key caps in columns headed [here] and [there], so the menu is where the chords are learned. [choose] is
 * what the key hints say A does; [alternate] what X does, null when no row has a second choice.
 */
class PopupShortcuts(val choose: String, val here: String, val there: String? = null, val alternate: String? = null)

/**
 * Content of one modal popup. [capture], when set, receives every physical key press and release instead of
 * popup navigation (controller rebinding). [selected] counts the text field (when present) as entry 0.
 * [shortcuts] marks a menu of chords ([PopupShortcuts]).
 */
class PopupSpec(
    val title: String,
    val message: String? = null,
    val items: List<PopupItem>,
    val text: PopupText? = null,
    val capture: ((code: Int, down: Boolean) -> Unit)? = null,
    selected: Int = 0,
    val shortcuts: PopupShortcuts? = null,
    /** End a temporary activity when leaving this menu, including Back or closing the entire stack. */
    val onDismiss: (() -> Unit)? = null,
) {
    var selected = selected
    val entries: Int get() = items.size + if (text != null) 1 else 0
    fun itemIndex(entry: Int) = entry - if (text != null) 1 else 0
    fun selectable(entry: Int) = items.getOrNull(itemIndex(entry))?.heading != true
}

/**
 * The app's modal popups: one stack shown by one display's [PopupView] (on Android, inside one host root, never a
 * Dialog, PopupWindow or other system window). Choosing an item that opens another popup keeps the chooser underneath as the
 * "Back" target; choosing a final item closes the whole stack. Popups shown while others are open
 * (asynchronous errors) stack on top and reveal what they covered when dismissed.
 */
class Popups(private val layers: (Int) -> PopupView?, private val displays: () -> Collection<Int>) {
    private val stack = ArrayList<PopupSpec>()
    private var wasOpen = false

    /** Host index currently showing the popups. */
    var display = 0
        private set

    /** Called when the stack opens or closes completely. */
    var onOpenChanged: ((Boolean) -> Unit)? = null

    val isOpen: Boolean get() = stack.isNotEmpty()
    val top: PopupSpec? get() = stack.lastOrNull()

    /** Controller bindings named in the popup's key hints. */
    var keys: org.thortracker.input.Keymap = org.thortracker.input.Keymap.DEFAULT

    /** True while the top popup's text field has keyboard focus, so typing keys must reach it. */
    val typing: Boolean get() = isOpen && layers(display)?.fieldFocused == true

    fun show(spec: PopupSpec, display: Int) {
        if (stack.isEmpty()) this.display = display
        stack += spec
        render()
    }

    /** Refreshes the top popup, retaining its cursor by default. Pass false when the actions have changed. */
    fun replaceTop(spec: PopupSpec, keepSelection: Boolean = true) {
        val old = stack.removeLastOrNull() ?: return show(spec, display)
        if (keepSelection) spec.selected = old.selected.coerceIn(0, spec.entries - 1)
        stack += spec
        render()
    }

    /** Leaves the top popup, revealing the one underneath (or closing). */
    fun back() {
        if (stack.isEmpty()) return
        stack.removeAt(stack.lastIndex).onDismiss?.invoke()
        render()
    }

    fun closeAll() {
        if (stack.isEmpty()) return
        while (stack.isNotEmpty()) stack.removeAt(stack.lastIndex).onDismiss?.invoke()
        render()
    }

    /** Cancels any pending button capture (pause, display loss); returns true if one was waiting. */
    fun dropCaptures(): Boolean {
        if (!stack.removeAll { it.capture != null }) return false
        render()
        return true
    }

    /** The host showing the popups went away: continue on the primary display. */
    fun rehome() {
        if (display != 0 && display !in displays()) { display = 0; render() }
    }

    /** Runs entry [entry] of the top popup, as tapped or pressed with A. */
    fun choose(entry: Int) {
        val spec = top ?: return
        val target = entry.coerceIn(0, spec.entries - 1)
        if (!spec.selectable(target)) return
        spec.selected = target
        layers(display)?.chosen(target)
        val index = spec.itemIndex(spec.selected)
        if (index < 0) { layers(display)?.focusField(); render(); return }
        val action = spec.items[index].action ?: return back()
        run(spec, action)
    }

    /** Runs entry [entry]'s second choice ([PopupItem.alternate], X), when it has one. */
    fun chooseAlternate(entry: Int) {
        val spec = top ?: return
        val alternate = spec.items.getOrNull(spec.itemIndex(entry))?.alternate ?: return
        spec.selected = entry
        layers(display)?.chosen(entry)
        run(spec, alternate)
    }

    private fun run(spec: PopupSpec, action: () -> Unit) {
        val depth = stack.size
        action()
        // A final choice closes everything; one that opened a popup keeps its menu as the Back target.
        if (stack.size <= depth && stack.lastOrNull() === spec) return closeAll()
        render()
    }

    /** Controller and keyboard input for the top popup (logical, remapped [code]). */
    fun handleKey(code: Int, down: Boolean, repeat: Int): Boolean {
        val spec = top ?: return false
        val layer = layers(display)
        val typing = layer?.fieldFocused == true
        val fresh = down && repeat == 0
        when (code) {
            Keys.DPAD_UP, Keys.DPAD_DOWN -> {
                if (down) move(spec, if (code == Keys.DPAD_UP) -1 else 1)
            }
            Keys.DPAD_LEFT, Keys.DPAD_RIGHT -> if (typing) return false
            Keys.BUTTON_L1, Keys.PAGE_UP -> if (down) layer?.page(-1)
            Keys.BUTTON_R1, Keys.PAGE_DOWN -> if (down) layer?.page(1)
            Keys.BUTTON_A, Keys.DPAD_CENTER -> if (fresh) choose(spec.selected)
            Keys.ENTER, Keys.NUMPAD_ENTER -> if (fresh) {
                // Enter in the text field submits with the first (primary) item.
                if (spec.text != null && spec.selected == 0) choose(1) else choose(spec.selected)
            }
            Keys.BUTTON_X -> if (typing) return false else if (fresh) chooseAlternate(spec.selected)
            Keys.BUTTON_B, Keys.BACK, Keys.ESCAPE -> if (fresh) back()
            Keys.BUTTON_MODE, Keys.MENU -> if (fresh) closeAll()
            else -> if (typing || !(Keys.isGamepadButton(code) || code == Keys.SPACE)) return false
        }
        return true
    }

    private fun move(spec: PopupSpec, delta: Int) {
        var next = (spec.selected + delta).coerceIn(0, spec.entries - 1)
        while (!spec.selectable(next) && next + delta in 0 until spec.entries) next += delta
        val layer = layers(display)
        if (next == spec.selected || !spec.selectable(next)) { layer?.page(delta); return }
        spec.selected = next
        layer?.select(next)
    }

    private fun render() {
        val open = stack.isNotEmpty()
        var target = layers(display)
        if (open && target == null) { display = 0; target = layers(0) }
        for (index in displays()) layers(index)?.takeIf { it !== target || !open }?.hide()
        if (open) target?.show(stack.last(), stack.size > 1, this)
        if (open != wasOpen) { wasOpen = open; onOpenChanged?.invoke(open) }
    }
}

/** Shows the popup stack on one display. Android uses real Views (accessible, with a system text field). */
interface PopupView {
    /** True while the text field has keyboard focus. */
    val fieldFocused: Boolean
    fun show(spec: PopupSpec, hasParent: Boolean, popups: Popups)
    fun hide()
    /** Moves the visible cursor to [entry] and scrolls it into view. */
    fun select(entry: Int)
    fun page(direction: Int)
    /** Gives the text field keyboard focus (and a soft keyboard where there is one). */
    fun focusField()
    /** [entry] was chosen (A or a tap) and its action is about to run: a view may show it; none has to. */
    fun chosen(entry: Int) {}
}

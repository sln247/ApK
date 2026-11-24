package com.example.ui.components

import android.graphics.Rect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import kotlin.math.roundToInt

/**
 * Lifecycle-safe [TextToolbar] that guards against duplicate/re-entrant [ActionMode.finish] calls
 * on [ActionMode.TYPE_FLOATING], preventing DecorView "Destroying unexpected ActionMode" errors
 * when Compose text fields leave composition or dialogs close.
 */
class SafeTextToolbar(private val view: View) : TextToolbar {

    override var status: TextToolbarStatus = TextToolbarStatus.Hidden
        private set

    private var actionMode: ActionMode? = null
    private var isActionModeDestroyed: Boolean = false

    private var contentRect: ComposeRect = ComposeRect.Zero
    private var onCopy: (() -> Unit)? = null
    private var onPaste: (() -> Unit)? = null
    private var onCut: (() -> Unit)? = null
    private var onSelectAll: (() -> Unit)? = null

    override fun showMenu(
        rect: ComposeRect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?
    ) {
        contentRect = rect
        onCopy = onCopyRequested
        onPaste = onPasteRequested
        onCut = onCutRequested
        onSelectAll = onSelectAllRequested

        if (!view.isAttachedToWindow) {
            hide()
            return
        }

        val current = actionMode
        if (current == null || isActionModeDestroyed) {
            isActionModeDestroyed = false
            val started = runCatching {
                view.startActionMode(FloatingCallback(), ActionMode.TYPE_FLOATING)
            }.getOrNull()
            actionMode = started
            status = if (started != null) TextToolbarStatus.Shown else TextToolbarStatus.Hidden
        } else {
            runCatching { current.invalidateContentRect() }
            status = TextToolbarStatus.Shown
        }
    }

    override fun hide() {
        status = TextToolbarStatus.Hidden
        val current = actionMode
        actionMode = null
        if (current != null && !isActionModeDestroyed) {
            isActionModeDestroyed = true
            if (view.isAttachedToWindow) {
                runCatching { current.finish() }
            }
        }
    }

    private inner class FloatingCallback : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean {
            if (menu == null) return false
            onCopy?.let { menu.add(0, MENU_COPY, 0, android.R.string.copy).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM) }
            onPaste?.let { menu.add(0, MENU_PASTE, 1, android.R.string.paste).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM) }
            onCut?.let { menu.add(0, MENU_CUT, 2, android.R.string.cut).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM) }
            onSelectAll?.let { menu.add(0, MENU_SELECT_ALL, 3, android.R.string.selectAll).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM) }
            return menu.size() > 0
        }

        override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean {
            if (menu == null) return false
            menu.clear()
            onCopy?.let { menu.add(0, MENU_COPY, 0, android.R.string.copy).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM) }
            onPaste?.let { menu.add(0, MENU_PASTE, 1, android.R.string.paste).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM) }
            onCut?.let { menu.add(0, MENU_CUT, 2, android.R.string.cut).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM) }
            onSelectAll?.let { menu.add(0, MENU_SELECT_ALL, 3, android.R.string.selectAll).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM) }
            return true
        }

        override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean {
            when (item?.itemId) {
                MENU_COPY -> onCopy?.invoke()
                MENU_PASTE -> onPaste?.invoke()
                MENU_CUT -> onCut?.invoke()
                MENU_SELECT_ALL -> onSelectAll?.invoke()
                else -> return false
            }
            if (mode != null && !isActionModeDestroyed) {
                isActionModeDestroyed = true
                if (actionMode === mode) {
                    actionMode = null
                }
                status = TextToolbarStatus.Hidden
                runCatching { mode.finish() }
            }
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode?) {
            isActionModeDestroyed = true
            if (actionMode === mode) {
                actionMode = null
            }
            status = TextToolbarStatus.Hidden
        }

        override fun onGetContentRect(mode: ActionMode?, view: View?, outRect: Rect?) {
            outRect?.set(
                contentRect.left.roundToInt(),
                contentRect.top.roundToInt(),
                contentRect.right.roundToInt(),
                contentRect.bottom.roundToInt()
            )
        }
    }

    private companion object {
        const val MENU_COPY = 1
        const val MENU_PASTE = 2
        const val MENU_CUT = 3
        const val MENU_SELECT_ALL = 4
    }
}

@Composable
fun ProvideSafeTextToolbar(content: @Composable () -> Unit) {
    val view = LocalView.current
    val safeToolbar = remember(view) { SafeTextToolbar(view) }
    DisposableEffect(safeToolbar) {
        onDispose { safeToolbar.hide() }
    }
    CompositionLocalProvider(LocalTextToolbar provides safeToolbar) {
        content()
    }
}

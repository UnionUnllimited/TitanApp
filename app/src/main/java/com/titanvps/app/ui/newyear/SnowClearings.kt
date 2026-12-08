package com.titanvps.app.ui.newyear

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.modifier.ModifierLocalModifierNode
import androidx.compose.ui.modifier.modifierLocalMapOf
import androidx.compose.ui.modifier.modifierLocalOf
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo

/**
 * Where on Главная there is text with no background of its own (the name and the greeting, the
 * status, the list's caption), in the root's px: the snow behind fades out round it, so that a
 * flake never sits on a letter. Cards, chips and the slider are opaque and cover it anyway.
 */
@Stable
internal class SnowClearings {
    internal val areas = mutableStateMapOf<Any, Rect>()
}

/**
 * The text inside marks itself in [clearings] ([snowClear]); without them (out of season, the
 * decorations off) nothing is marked.
 */
internal fun Modifier.snowClearings(clearings: SnowClearings?): Modifier = this then ClearingsElement(clearings)

/** Keeps the season's snow off this text (see [SnowClearings]). */
internal fun Modifier.snowClear(): Modifier = this then ClearElement

private val LocalClearings = modifierLocalOf<SnowClearings?> { null }

private class ClearingsElement(private val clearings: SnowClearings?) : ModifierNodeElement<ClearingsNode>() {
    override fun create() = ClearingsNode(clearings)

    override fun update(node: ClearingsNode) = node.update(clearings)

    override fun InspectorInfo.inspectableProperties() {
        name = "snowClearings"
    }

    override fun hashCode(): Int = System.identityHashCode(clearings)

    override fun equals(other: Any?): Boolean = other is ClearingsElement && other.clearings === clearings
}

private class ClearingsNode(clearings: SnowClearings?) : Modifier.Node(), ModifierLocalModifierNode {
    override val providedValues = modifierLocalMapOf(LocalClearings to clearings)

    fun update(clearings: SnowClearings?) = provide(LocalClearings, clearings)
}

private object ClearElement : ModifierNodeElement<ClearNode>() {
    override fun create() = ClearNode()

    override fun update(node: ClearNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "snowClear"
    }

    override fun hashCode(): Int = 0

    override fun equals(other: Any?): Boolean = other === this
}

private class ClearNode : Modifier.Node(), GlobalPositionAwareModifierNode, ModifierLocalModifierNode {

    /** Where it is marked now. */
    private var marked: SnowClearings? = null

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val clearings = LocalClearings.current
        if (clearings !== marked) {
            marked?.areas?.remove(this)
            marked = clearings
        }
        if (clearings == null) return
        // Scrolled out of the list's sight: nothing to keep clear.
        val bounds = coordinates.boundsInRoot()
        if (bounds.isEmpty) {
            clearings.areas.remove(this)
        } else if (clearings.areas[this] != bounds) {
            clearings.areas[this] = bounds
        }
    }

    override fun onDetach() {
        marked?.areas?.remove(this)
        marked = null
    }
}

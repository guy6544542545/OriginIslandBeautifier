package zrx.zeroxware.core

import android.view.View
import android.view.ViewGroup

/** The direct children, bottom one first; the group must not change meanwhile. */
internal val ViewGroup.children: Sequence<View> get() = (0 until childCount).asSequence().map(::getChildAt)

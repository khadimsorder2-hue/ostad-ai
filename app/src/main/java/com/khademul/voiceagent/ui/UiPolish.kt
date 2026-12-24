package com.khademul.voiceagent.ui

import android.animation.AnimatorInflater
import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.CompoundButton
import android.widget.EditText
import com.khademul.voiceagent.R

/** App-wide motion: press-scale on every tappable view and a soft entrance. */
object UiPolish {
    fun press(v: View) {
        if (v.isClickable && v !is EditText && v !is CompoundButton) {
            v.stateListAnimator = AnimatorInflater.loadStateListAnimator(v.context, R.animator.press_scale)
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) press(v.getChildAt(i))
    }

    fun enter(activity: Activity) {
        val content = activity.findViewById<View>(android.R.id.content) ?: return
        content.alpha = 0f
        content.translationY = 18f * activity.resources.displayMetrics.density
        content.animate().alpha(1f).translationY(0f).setDuration(280L)
            .setInterpolator(DecelerateInterpolator()).start()
    }
}

package com.tvnha.app

import android.view.View

object Ui {
    fun focusScale(v: View, scale: Float = 1.06f) {
        v.setOnFocusChangeListener { view, has ->
            val s = if (has) scale else 1f
            view.animate().scaleX(s).scaleY(s).setDuration(140).start()
        }
    }
}

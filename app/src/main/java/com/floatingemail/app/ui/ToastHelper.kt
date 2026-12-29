package com.floatingemail.app.ui

import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.TextView
import android.widget.Toast
import com.floatingemail.app.R

object ToastHelper {
    @Suppress("DEPRECATION")
    fun showBranded(context: Context, message: String) {
        val view = LayoutInflater.from(context).inflate(R.layout.layout_custom_toast, null)
        view.findViewById<TextView>(R.id.tv_toast_text).text = message
        Toast(context).apply {
            duration = Toast.LENGTH_SHORT
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, 120)
            this.view = view; show()
        }
    }
}

package com.jelan.gaspass

import android.app.Activity
import android.content.Context
import android.view.View
import android.view.inputmethod.InputMethodManager

/** Sembunyikan keyboard dan lepas fokus dari kolom input. */
fun Activity.hideKeyboard(vararg inputs: View?) {
    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    val token = (currentFocus ?: inputs.firstOrNull { it != null } ?: window.decorView).windowToken
    imm.hideSoftInputFromWindow(token, 0)
    inputs.forEach { it?.clearFocus() }
    currentFocus?.clearFocus()
}

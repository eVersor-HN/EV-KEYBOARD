package com.eversorhn.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi

/**
 * Inline autofill (Android 11+): the user's password manager offers logins, addresses or cards
 * as chips in the suggestion bar. The chips are drawn by the system from the password manager's
 * data; the keyboard never sees their content.
 */
@RequiresApi(Build.VERSION_CODES.R)
object InlineAutofill {

    fun request(context: Context, palette: Palette, stripHeightPx: Int): InlineSuggestionsRequest {
        val dp = context.resources.displayMetrics.density
        val style = InlineSuggestionUi.newStyleBuilder()
            .setChipStyle(
                ViewStyle.Builder()
                    .setBackgroundColor(palette.surface)
                    .setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
                    .build()
            )
            .setTitleStyle(TextViewStyle.Builder().setTextColor(palette.text).setTextSize(14f).build())
            .setSubtitleStyle(TextViewStyle.Builder().setTextColor(palette.muted).setTextSize(12f).build())
            .setStartIconStyle(androidx.autofill.inline.common.ImageViewStyle.Builder().setLayoutMargin(0, 0, (6 * dp).toInt(), 0).build())
            .build()
        val styles: Bundle = UiVersions.newStylesBuilder().addStyle(style).build()
        val h = (stripHeightPx * 0.8f).toInt()
        val spec = InlinePresentationSpec.Builder(Size((80 * dp).toInt(), h), Size((320 * dp).toInt(), h))
            .setStyle(styles).build()
        return InlineSuggestionsRequest.Builder(listOf(spec)).setMaxSuggestionCount(6).build()
    }

    /** Inflates the chips of [response] into [row] (cleared first); calls [done] with their count. */
    @SuppressLint("NewApi")
    fun show(context: Context, response: InlineSuggestionsResponse, row: LinearLayout, stripHeightPx: Int, done: (Int) -> Unit) {
        row.removeAllViews()
        val list = response.inlineSuggestions
        if (list.isEmpty()) { done(0); return }
        val dp = context.resources.displayMetrics.density
        val h = (stripHeightPx * 0.8f).toInt()
        var added = 0
        for (s in list) {
            s.inflate(context, Size(ViewGroup.LayoutParams.WRAP_CONTENT, h), context.mainExecutor) { view ->
                if (view != null) {
                    val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h).apply {
                        marginStart = (4 * dp).toInt(); marginEnd = (4 * dp).toInt(); gravity = Gravity.CENTER_VERTICAL
                    }
                    row.addView(view, lp)
                    added++
                }
                done(added)
            }
        }
    }

    fun newBar(context: Context): Pair<HorizontalScrollView, LinearLayout> {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            visibility = android.view.View.GONE
        }
        return scroll to row
    }
}

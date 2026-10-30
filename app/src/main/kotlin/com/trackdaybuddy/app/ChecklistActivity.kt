package com.trackdaybuddy.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.trackdaybuddy.app.ui.TrackChecklist

/**
 * The trackday checklist, tickable.
 *
 * Ticks are saved as they are made, because this is read in a pit lane between
 * sessions and the app will be backgrounded, killed and reopened a dozen times in a
 * day. A checklist that forgets where you were is worse than a printed one.
 */
public class ChecklistActivity : Activity() {

    private lateinit var progress: TextView
    private val boxes = mutableListOf<Pair<String, CheckBox>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(PAD, PAD, PAD, PAD)
        }

        progress = TextView(this).apply {
            setTextColor(Color.rgb(120, 200, 255))
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 8)
        }
        content.addView(progress)

        val done = prefs().getStringSet(KEY, emptySet()).orEmpty()
        for (section in TrackChecklist.sections) {
            content.addView(heading(section.title))
            for (item in section.items) {
                val box = CheckBox(this).apply {
                    text = item.text
                    isChecked = item.id in done
                    setTextColor(Color.WHITE)
                    setTypeface(Typeface.MONOSPACE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    // A gloved thumb in a pit lane, not a mouse.
                    setPadding(20, 22, 0, 22)
                    setOnCheckedChangeListener { _, _ -> save() }
                }
                boxes += item.id to box
                content.addView(box)
            }
        }

        content.addView(
            Button(this).apply {
                text = "Clear all ticks"
                setTypeface(Typeface.MONOSPACE)
                setOnClickListener {
                    for ((_, box) in boxes) box.isChecked = false
                    save()
                }
            },
        )

        setContentView(
            ScrollView(this).apply {
                setBackgroundColor(Color.BLACK)
                addView(
                    content,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            },
        )
        showProgress()
    }

    private fun save() {
        prefs().edit()
            .putStringSet(KEY, boxes.filter { it.second.isChecked }.map { it.first }.toSet())
            .apply()
        showProgress()
    }

    private fun showProgress() {
        val ticked = boxes.count { it.second.isChecked }
        progress.text = "$ticked of ${boxes.size} done"
    }

    private fun prefs() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun heading(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.rgb(120, 200, 255))
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setPadding(0, 36, 0, 6)
    }

    private companion object {
        const val PREFS = "trackday-buddy"
        const val KEY = "checklist_done"
        const val PAD = 32
    }
}

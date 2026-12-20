package ir.hesabyar.app

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

internal data class PersonOption(
    val value: String,
    val personId: String,
    val title: String,
    val subtitle: String = ""
)

internal fun MainActivity.personOptions(): List<PersonOption> = ledger.items(RecordType.PERSON).map { record ->
    PersonOption(record.id, record.id, ledger.personName(record.id))
}

internal fun MainActivity.choosePersonOption(
    title: String,
    options: List<PersonOption>,
    selected: String? = null,
    onSelect: (String) -> Unit
) {
    val form = Form(this)
    val search = form.field("جستجوی نام یا نام مستعار", caption = false)
    val indexed = options.map { option ->
        option to listOf(option.title, option.subtitle, ledger.name(option.personId), ledger.personName(option.personId))
            .joinToString(" ").searchKey()
    }
    var matches = options
    val adapter = object : BaseAdapter() {
        override fun getCount() = matches.size
        override fun getItem(position: Int) = matches[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = getItem(position)
            val row = (convertView as? LinearLayout) ?: column().apply {
                minimumHeight = dp(48)
                gravity = Gravity.CENTER_VERTICAL
                pad(this, 12, 8)
                addView(text("", 15, ui.ink))
                addView(text("", 12, ui.muted))
            }
            row.background = ripple(if (item.value == selected) ui.soft else ui.surface, 12)
            (row.getChildAt(0) as TextView).text = item.title
            (row.getChildAt(1) as TextView).apply {
                text = item.subtitle
                visibility = if (item.subtitle.isBlank()) View.GONE else View.VISIBLE
            }
            return row
        }
    }
    val empty = text(if (options.isEmpty()) "شخصی برای انتخاب وجود ندارد." else "شخصی پیدا نشد.", 14, ui.muted).apply {
        gravity = Gravity.CENTER
    }
    val results = ListView(this).apply {
        this.adapter = adapter
        divider = null
        dividerHeight = 0
    }
    val panel = FrameLayout(this).apply {
        addView(results, FrameLayout.LayoutParams(-1, -1))
        addView(empty, FrameLayout.LayoutParams(-1, -1))
    }
    results.emptyView = empty
    form.layout.minimumHeight = dp(390)
    form.layout.addView(panel, LinearLayout.LayoutParams(-1, 0, 1f))
    search.onEdit {
        val words = search.text.toString().searchKey().split(Regex("\\s+")).filter(String::isNotBlank)
        matches = indexed.filter { (_, key) -> words.all(key::contains) }.map { it.first }
        adapter.notifyDataSetChanged()
        results.setSelection(0)
    }
    val dialog = modal(title).setView(form.layout).create()
    results.setOnItemClickListener { _, _, position, _ ->
        val value = adapter.getItem(position).value
        dialog.dismiss()
        onSelect(value)
    }
    dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    dialog.showRtl()
}

internal fun MainActivity.personSelect(
    form: Form,
    label: String,
    options: List<PersonOption>,
    selected: String,
    placeholder: String = "انتخاب شخص",
    changed: (String) -> Unit = {}
): Selection<String> {
    fun caption(value: String) = getString(R.string.person_combo_display,
        options.firstOrNull { it.value == value }?.title ?: placeholder)
    form.label(label)
    val button = action(caption(selected)) {}
    val result = Selection(selected) { button.text = caption(it) }
    button.setOnClickListener {
        choosePersonOption(label, options, result.value) {
            result.value = it
            changed(it)
        }
    }
    form.layout.addView(button)
    space(form.layout, 10)
    return result
}

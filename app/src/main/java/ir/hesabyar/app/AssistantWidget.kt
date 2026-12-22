package ir.hesabyar.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class AssistantWidgetActivity : MainActivity()

class AssistantWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { manager.updateAppWidget(it, views(context, it)) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) refresh(context)
    }

    companion object {
        private const val PATTERN = "ir.hesabyar.app.widget.PATTERN"
        private const val MANUAL = "ir.hesabyar.app.widget.MANUAL"

        internal fun protectedIntent(context: Context, manual: Boolean = false) =
            Intent(context, AssistantWidgetActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                action = if (manual) MANUAL else PATTERN
            }

        internal fun isManual(intent: Intent) = intent.action == MANUAL

        internal fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, AssistantWidget::class.java)
            manager.getAppWidgetIds(component).forEach { manager.updateAppWidget(it, views(context, it)) }
        }

        internal fun views(context: Context, id: Int) = RemoteViews(context.packageName, R.layout.assistant_widget).apply {
            fun click(view: Int, manual: Boolean) {
                setOnClickPendingIntent(view, PendingIntent.getActivity(context, id, protectedIntent(context, manual),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
            click(R.id.assistant_widget_hint, false)
            click(R.id.assistant_widget_add, true)
            if (!context.assistantEnabled()) setTextViewText(R.id.assistant_widget_hint, "فعال‌سازی دستیار")
        }
    }
}

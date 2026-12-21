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
        ids.forEach { manager.updateAppWidget(it, views(context)) }
    }

    companion object {
        internal fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, AssistantWidget::class.java)
            manager.updateAppWidget(component, views(context))
        }

        private fun views(context: Context) = RemoteViews(context.packageName, R.layout.assistant_widget).apply {
            val intent = Intent(context, AssistantWidgetActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            val open = PendingIntent.getActivity(context, 23, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            setOnClickPendingIntent(R.id.assistant_widget_open, open)
            setTextViewText(R.id.assistant_widget_hint,
                if (context.assistantEnabled()) "گفتن یا نوشتن درخواست" else "برای فعال‌سازی، تنظیمات را باز کنید")
        }
    }
}

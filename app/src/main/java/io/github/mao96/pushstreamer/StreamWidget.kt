package io.github.mao96.pushstreamer

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import io.github.mao96.streamcore.service.StreamService

/** Home-screen button: tap to open the app and go live, or to stop everything while live. */
class StreamWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { manager.updateAppWidget(it, views(context)) }
    }

    companion object {
        fun refresh(context: Context) {
            val m = AppWidgetManager.getInstance(context) ?: return
            val ids = m.getAppWidgetIds(ComponentName(context, StreamWidget::class.java))
            if (ids.isNotEmpty()) ids.forEach { m.updateAppWidget(it, views(context)) }
        }

        private fun views(context: Context): RemoteViews {
            val live = StreamService.isAnyLive
            val tap = if (live) {
                PendingIntent.getService(
                    context, 10, Intent(context, StreamService::class.java).setAction(StreamService.ACTION_STOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            } else {
                PendingIntent.getActivity(
                    context, 11,
                    Intent(context, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(MainActivity.EXTRA_AUTO_START, true),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            }
            return RemoteViews(context.packageName, R.layout.widget_stream).apply {
                setTextViewText(R.id.widgetText, context.getString(if (live) R.string.widget_stop else R.string.widget_start))
                setInt(R.id.widgetRoot, "setBackgroundResource", if (live) R.drawable.bg_widget_live else R.drawable.bg_widget)
                setOnClickPendingIntent(R.id.widgetRoot, tap)
            }
        }
    }
}

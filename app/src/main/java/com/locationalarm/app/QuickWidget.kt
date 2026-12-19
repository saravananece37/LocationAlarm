package com.locationalarm.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class QuickWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) appWidgetManager.updateAppWidget(id, build(context))
    }

    companion object {
        fun build(ctx: Context): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_quick)
            val q = Store(ctx).quick()
            rv.setTextViewText(R.id.wName, if (q == null) "Set a quick place in the app" else "${Tags.label(q.tag)} ${q.name}")
            val pi = PendingIntent.getActivity(
                ctx, 7,
                Intent(ctx, MainActivity::class.java)
                    .setAction(MainActivity.ACTION_QUICK)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            rv.setOnClickPendingIntent(R.id.wRoot, pi)
            return rv
        }

        fun refresh(ctx: Context) {
            val m = AppWidgetManager.getInstance(ctx)
            val ids = m.getAppWidgetIds(ComponentName(ctx, QuickWidget::class.java))
            for (id in ids) m.updateAppWidget(id, build(ctx))
        }
    }
}

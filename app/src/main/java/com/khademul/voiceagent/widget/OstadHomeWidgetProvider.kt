package com.khademul.voiceagent.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import com.khademul.voiceagent.AiChatActivity
import com.khademul.voiceagent.FeatureHubActivity
import com.khademul.voiceagent.MainActivity
import com.khademul.voiceagent.OstadStudioActivity
import com.khademul.voiceagent.R

/**
 * Ostad v10.0 Home Screen Quick-Launch App Widget.
 * Gives instant 1-tap access from the Android launcher to Voice Command,
 * AI Chat, Hands-Free Floating Orb, and Ostad Studio v10.
 */
class OstadHomeWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (widgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_ostad_home)

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)

            val voiceIntent = Intent(context, MainActivity::class.java).apply {
                putExtra("AUTO_LISTEN", true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            views.setOnClickPendingIntent(R.id.wBtnVoice, PendingIntent.getActivity(context, 101, voiceIntent, flags))

            val chatIntent = Intent(context, AiChatActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            views.setOnClickPendingIntent(R.id.wBtnChat, PendingIntent.getActivity(context, 102, chatIntent, flags))

            val hfIntent = Intent(context, FeatureHubActivity::class.java).apply {
                putExtra(FeatureHubActivity.EXTRA_FEATURE, FeatureHubActivity.FEAT_HANDSFREE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            views.setOnClickPendingIntent(R.id.wBtnHandsFree, PendingIntent.getActivity(context, 103, hfIntent, flags))

            val studioIntent = Intent(context, OstadStudioActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            views.setOnClickPendingIntent(R.id.wBtnStudio, PendingIntent.getActivity(context, 104, studioIntent, flags))

            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }
}

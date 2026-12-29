package com.hallan.hotmanager

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.StatFs
import android.widget.RemoteViews

/**
 * Next-Gen Home Screen Hub Widget showing live Storage bar, MWCvpn status,
 * and instant one-tap shortcuts to Search, MWCvpn, Baby Box Vault, and PDF Studio.
 */
class MwcStatusWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(c: Context, manager: AppWidgetManager, ids: IntArray) {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        for (id in ids) {
            val rv = RemoteViews(c.packageName, R.layout.widget_mwc_hub)
            runCatching {
                val sf = StatFs(Environment.getExternalStorageDirectory().path)
                val total = sf.totalBytes.coerceAtLeast(1L)
                val free = sf.availableBytes
                val used = (total - free).coerceAtLeast(0L)
                val pct = ((used * 100L) / total).toInt().coerceIn(0, 100)
                rv.setProgressBar(R.id.hub_bar, 100, pct, false)
                rv.setTextViewText(R.id.hub_storage, "Storage: ${U.size(used)} / ${U.size(total)} ($pct%)")
            }
            val vpnLabel = when {
                MwcVpnEngine.connected -> "VPN: Connected"
                MwcVpnEngine.connecting -> "VPN: Connecting…"
                else -> "VPN: Standby"
            }
            rv.setTextViewText(R.id.hub_vpn_status, vpnLabel)
            rv.setOnClickPendingIntent(R.id.hub_root, PendingIntent.getActivity(c, 81, Intent(c, MainActivity::class.java), flags))
            rv.setOnClickPendingIntent(R.id.hub_btn_vpn, PendingIntent.getActivity(c, 82, Intent(c, MwcVpnActivity::class.java), flags))
            rv.setOnClickPendingIntent(R.id.hub_btn_search, PendingIntent.getActivity(c, 83, Intent(c, SearchActivity::class.java), flags))
            rv.setOnClickPendingIntent(R.id.hub_btn_pdf, PendingIntent.getActivity(c, 84, Intent(c, PdfStudioActivity::class.java), flags))
            rv.setOnClickPendingIntent(R.id.hub_btn_vault, PendingIntent.getActivity(c, 85, Intent(c, VaultActivity::class.java), flags))
            manager.updateAppWidget(id, rv)
        }
    }
}

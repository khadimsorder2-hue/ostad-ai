package com.khademul.voiceagent.service

import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.khademul.voiceagent.MainActivity

/**
 * Ostad v10.0 Quick Settings Tile.
 * Fixes v9.1 intent extra mismatch ("AUTO_LISTEN_SKY" -> "AUTO_START_VOICE").
 */
@RequiresApi(Build.VERSION_CODES.N)
class OstadQuickTileService : TileService() {
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("AUTO_START_VOICE", true)
        }
        startActivity(intent)
    }
}

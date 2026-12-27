package com.codex.remote.notify

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.codex.remote.MainActivity
import com.codex.remote.R
import com.codex.remote.settings.SettingsRepo
import com.codex.remote.widget.RemoteWidget

class RemoteTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        try {
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            startActivityAndCollapse(intent)
        } catch (_: Exception) {}
    }

    companion object {
        fun update(context: Context) {
            try {
                val settings = SettingsRepo.get(context)
                val pending = settings.widgetPending()
                val running = settings.widgetRunning()
                val service = context as? RemoteTileService
                val tile = service?.qsTile
                if (tile != null) {
                    tile.state = if (pending > 0) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    tile.title = "Codex Remote"
                    tile.subtitle = when {
                        pending > 0 -> "待你处理 $pending 项"
                        running.isNotEmpty() -> "运行中：$running"
                        else -> "已连接"
                    }
                    tile.icon = Icon.createWithResource(context, R.drawable.ic_stat_remote)
                    tile.updateTile()
                }
            } catch (_: Exception) {}
        }
    }
}

package com.takegai.fastcode.screen;

import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import com.takegai.fastcode.R;

/**
 * 标准版的快捷设置磁贴：下拉通知栏点一下「取件码」直接读当前屏幕，
 * 不打开 App。
 *
 * <p>无障碍已授权就让 {@link HarvestService} 读当前窗口；还没授权时点磁贴会
 * 提示先去开无障碍，不会静默失败。</p>
 *
 * <p>点击后的实际读取由 {@link TileScanActivity} 完成：先让系统收起通知栏，
 * 等转场结束再交给无障碍，避免把快捷面板本身读进去。</p>
 */
public final class ScanTileService extends TileService {

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        updateTile();
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onClick() {
        super.onClick();
        // 交给透明中转页：它负责让系统收起通知栏，然后再读真正的屏幕。
        // 这里直接读会把快捷面板本身读进去。
        Intent intent = TileScanActivity.intent(this);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // Android 14 起 Intent 版已废弃，PendingIntent 版才能稳定拉起中转页
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            } else {
                startActivityAndCollapse(intent);
            }
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "tile click failed", t);
            // 少数 ROM 会拦「磁贴直接拉 Activity」，退化成打开 App
            try {
                startActivity(intent);
            } catch (Throwable ignored) {
                // 拉不起来就算了，下次点还有机会
            }
        }
    }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) {
            return;
        }
        boolean ready = ScreenHarvest.isCaptureReady(this);
        tile.setState(ready ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(getString(R.string.tile_label));
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile_scan));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(getString(ready
                    ? R.string.tile_subtitle_ready : R.string.tile_subtitle_setup));
        }
        tile.updateTile();
    }

}

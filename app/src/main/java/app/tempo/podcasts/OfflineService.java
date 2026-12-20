package app.tempo.podcasts;

import android.app.*;
import android.content.Intent;
import android.os.Build;
import androidx.media3.exoplayer.offline.*;
import androidx.media3.exoplayer.scheduler.*;
import java.util.List;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class OfflineService extends DownloadService {
  public OfflineService() {
    super(404, 1000, "tempo-downloads", R.string.downloads_channel, R.string.downloads_description);
  }

  @Override
  protected androidx.media3.exoplayer.offline.DownloadManager getDownloadManager() {
    return TempoApp.get().audio.downloads();
  }

  @Override
  protected Scheduler getScheduler() {
    return new PlatformScheduler(this, 405);
  }

  @Override
  protected Notification getForegroundNotification(List<Download> downloads, int notMet) {
    if (Build.VERSION.SDK_INT >= 26)
      ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
          .createNotificationChannel(
              new NotificationChannel(
                  "tempo-downloads", "Offline episodes", NotificationManager.IMPORTANCE_LOW));
    Notification.Builder b =
        Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, "tempo-downloads")
            : new Notification.Builder(this);
    long total = 0;
    String title = "Preparing offline episodes";
    float percent = 0;
    int active = 0;
    for (Download d : downloads)
      if (d.state == Download.STATE_DOWNLOADING
          || d.state == Download.STATE_QUEUED
          || d.state == Download.STATE_RESTARTING) {
        total += d.getBytesDownloaded();
        if (d.getPercentDownloaded() >= 0) percent += d.getPercentDownloaded();
        active++;
      }
    return b.setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(title)
        .setContentText(
            notMet != 0
                ? "Waiting for the selected network"
                : AudioEngine.formatBytes(total) + " saved")
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setProgress(100, active == 0 ? 0 : (int) (percent / active), active == 0)
        .build();
  }
}

package app.tempo.podcasts;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import androidx.annotation.NonNull;
import androidx.work.*;

public class RefreshWorker extends Worker {
  public RefreshWorker(@NonNull Context c, @NonNull WorkerParameters p) {
    super(c, p);
  }

  @NonNull
  @Override
  public Result doWork() {
    TempoApp app = TempoApp.get();
    app.repository.refreshAll();
    if (!app.audio.hasAutomaticDownloadWork() || PlaybackPriority.isBlocked())
      return Result.success();
    try {
      if (app.store.prefs.getBoolean("auto_download", false)) setForegroundAsync(foreground()).get();
      app.audio.scheduleAutoDownloads();
    } catch (Exception ignored) {
      return Result.retry();
    }
    return Result.success();
  }

  @NonNull
  @Override
  public ForegroundInfo getForegroundInfo() {
    return foreground();
  }

  private ForegroundInfo foreground() {
    Context c = getApplicationContext();
    if (Build.VERSION.SDK_INT >= 26)
      ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE))
          .createNotificationChannel(
              new NotificationChannel(
                  "tempo-refresh", "Podcast refresh", NotificationManager.IMPORTANCE_LOW));
    Notification.Builder b =
        Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(c, "tempo-refresh")
            : new Notification.Builder(c);
    Notification n =
        b.setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Preparing your podcasts")
            .setContentText("Checking followed RSS feeds and offline episodes")
            .setContentIntent(
                PendingIntent.getActivity(
                    c,
                    1,
                    new Intent(c, MainActivity.class),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
            .setOngoing(true)
            .build();
    return Build.VERSION.SDK_INT >= 29
        ? new ForegroundInfo(406, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        : new ForegroundInfo(406, n);
  }
}

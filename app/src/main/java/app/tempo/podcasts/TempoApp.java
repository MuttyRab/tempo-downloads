package app.tempo.podcasts;

import android.app.Application;
import androidx.work.*;
import java.util.concurrent.TimeUnit;

public class TempoApp extends Application implements androidx.work.Configuration.Provider {
  private static TempoApp instance;
  public PodStore store;
  public Repository repository;
  public AudioEngine audio;
  DiscoveryRepository discovery;

  @Override
  public void onCreate() {
    super.onCreate();
    instance = this;
    store = new PodStore(this);
    if (store.historyResetPending()) store.deleteListeningHistory();
    repository = new Repository(this, store);
    audio = new AudioEngine(this, store);
    discovery = new DiscoveryRepository(this, store, repository);
    repository.io.execute(
        () ->
            WorkManager.getInstance(this)
                .enqueueUniquePeriodicWork(
                    "feed-refresh",
                    ExistingPeriodicWorkPolicy.KEEP,
                    new PeriodicWorkRequest.Builder(RefreshWorker.class, 6, TimeUnit.HOURS)
                        .setConstraints(
                            new Constraints.Builder()
                                .setRequiredNetworkType(NetworkType.CONNECTED)
                                .build())
                        .build()));
  }

  public static TempoApp get() {
    return instance;
  }

  @Override
  public androidx.work.Configuration getWorkManagerConfiguration() {
    return new androidx.work.Configuration.Builder()
        .setMinimumLoggingLevel(android.util.Log.ERROR)
        .build();
  }
}

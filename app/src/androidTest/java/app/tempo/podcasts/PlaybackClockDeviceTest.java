package app.tempo.podcasts;

import static org.junit.Assert.*;
import android.content.Intent;
import android.os.*;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.util.concurrent.atomic.*;
import okhttp3.mockwebserver.*;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Screen-on control for the preserved45-second screen-off timing failure. No timing bar is lowered. */
@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
public class PlaybackClockDeviceTest {
  private final AtomicInteger underruns=new AtomicInteger(),sinkErrors=new AtomicInteger();
  private TempoApp app;
  private final AtomicInteger trackRate=new AtomicInteger();
  private final AtomicBoolean trackOffload=new AtomicBoolean(),trackTunneling=new AtomicBoolean();
  private JSONObject snapshot()throws Exception{
    AtomicReference<JSONObject> result=new AtomicReference<>();
    PlaybackDeviceTest.main(()->{
      try{
        PlaybackService service=PlaybackService.active;
        JSONObject json=new JSONObject().put("elapsed_ms",SystemClock.elapsedRealtime())
            .put("wall_ms",System.currentTimeMillis()).put("service_alive",service!=null)
            .put("wanted",app.store.prefs.getBoolean("playback_wanted",false))
            .put("audio_underruns",underruns.get()).put("sink_errors",sinkErrors.get())
            .put("track_sample_rate",trackRate.get()).put("track_offload",trackOffload.get()).put("track_tunneling",trackTunneling.get());
        if(service!=null)json.put("position_ms",service.player.getCurrentPosition())
            .put("buffered_ms",service.player.getBufferedPosition())
            .put("duration_ms",service.player.getDuration())
            .put("state",service.player.getPlaybackState())
            .put("playing",service.player.isPlaying()).put("play_when_ready",service.player.getPlayWhenReady())
            .put("suppression_reason",service.player.getPlaybackSuppressionReason())
            .put("speed",service.player.getPlaybackParameters().speed)
            .put("rebuffer_events",service.bufferEvents());
        PowerManager power=(PowerManager)app.getSystemService(android.content.Context.POWER_SERVICE);
        json.put("interactive",power.isInteractive()).put("device_idle",power.isDeviceIdleMode());
        result.set(json);
      }catch(JSONException error){throw new AssertionError(error);}
    });return result.get();
  }
  private JSONObject measure(String label)throws Exception{
    JSONObject before=snapshot();
    long until=SystemClock.elapsedRealtime()+45_000;
    while(SystemClock.elapsedRealtime()<until){Thread.sleep(1000);assertNotNull("Foreground service stays alive",PlaybackService.active);}
    JSONObject after=snapshot();
    assertTrue("Requested playback is preserved",after.getBoolean("wanted"));
    assertTrue(after.getBoolean("play_when_ready"));
    return new JSONObject().put("phase",label).put("before",before).put("after",after)
        .put("elapsed_ms",after.getLong("elapsed_ms")-before.getLong("elapsed_ms"))
        .put("advance_ms",after.getLong("position_ms")-before.getLong("position_ms"));
  }
  private static String shell(String command)throws Exception{
    try(ParcelFileDescriptor fd=InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(command);
        InputStream input=new ParcelFileDescriptor.AutoCloseInputStream(fd)){
      ByteArrayOutputStream output=new ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;
      while((n=input.read(buffer))!=-1)output.write(buffer,0,n);
      return output.toString("UTF-8");
    }
  }
  private Models.Episode offline(BackgroundDeviceTest fixture)throws Exception{
    // Numeric loopback avoids a guest DNS dependency while seeding the durable download.
    // The server is closed before either clock phase, so neither phase can fetch audio.
    try(MockWebServer server=new MockWebServer()){
      server.setDispatcher(new Dispatcher(){
        @Override public MockResponse dispatch(RecordedRequest request){return fixture.fixture.response(request);}
      });
      server.start(java.net.InetAddress.getByAddress(new byte[]{127,0,0,1}),0);
      Models.Episode episode=fixture.fixture.fixture(server,"Offline screen on/off clock control");
      episode.duration=120000;
      Models.Feed feed=new Models.Feed();feed.show=app.store.show(episode.feed);feed.episodes.add(episode);app.store.mergeFeed(feed);
      PlaybackDeviceTest.main(()->{
        app.audio.downloads().setRequirements(new androidx.media3.exoplayer.scheduler.Requirements(0));
        app.audio.addDownload(episode);
      });
      PlaybackDeviceTest.await("complete durable offline clock fixture",90,()->app.audio.complete(episode));
      return episode;
    }
  }
  @Test public void compareFullyOfflineScreenOnAndOffClocksWithoutChangingTheContinuityThreshold()throws Exception{
    assertEquals("Diagnostic runs only in the disposable emulator","1",shell("getprop ro.kernel.qemu").trim());
    BackgroundDeviceTest fixture=new BackgroundDeviceTest();fixture.setup();app=fixture.app;
    app.store.prefs.edit().putBoolean("live_updates",false).putBoolean("autoplay",false).commit();
    ActivityScenario<MainActivity> activity=ActivityScenario.launch(MainActivity.class);
    JSONObject report=new JSONObject().put("sdk",Build.VERSION.SDK_INT).put("physical_device",false)
        .put("purpose","Control measurement; original45s >35s advancement test is unchanged");
    File result=new File(app.getFilesDir(),"playback-clock-diagnostic.json");
    try{
      Models.Episode episode=offline(fixture);
      PlaybackDeviceTest.await("playback service",60,()->PlaybackService.active!=null);
      PlaybackDeviceTest.main(()->PlaybackService.active.player.addAnalyticsListener(new AnalyticsListener(){
        @Override public void onAudioTrackInitialized(EventTime time,androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig config){trackRate.set(config.sampleRate);trackOffload.set(config.offload);trackTunneling.set(config.tunneling);}
        @Override public void onAudioUnderrun(EventTime time,int bufferSize,long bufferSizeMs,long elapsedSinceLastFeedMs){underruns.incrementAndGet();}
        @Override public void onAudioSinkError(EventTime time,Exception error){sinkErrors.incrementAndGet();}
      }));
      fixture.start(episode);
      assertTrue(app.audio.complete(episode));
      report.put("screen_on",measure("screen_on_with_activity"));
      report.put("audio_flinger_on",shell("dumpsys media.audio_flinger"));
      PlaybackDeviceTest.main(()->PlaybackService.active.onTaskRemoved(new Intent()));
      shell("input keyevent KEYCODE_HOME");activity.close();shell("input keyevent KEYCODE_SLEEP");
      report.put("screen_off",measure("screen_off_without_activity"));
      report.put("power_off",shell("dumpsys power"));
      report.put("audio_flinger_off",shell("dumpsys media.audio_flinger"));
      report.put("journal",PlaybackJournal.report(app,app.store.prefs));
      System.out.println("TEMPO_DEVICE offline_clock_control="+new JSONObject()
          .put("screen_on_advance_ms",report.getJSONObject("screen_on").getLong("advance_ms"))
          .put("screen_off_advance_ms",report.getJSONObject("screen_off").getLong("advance_ms"))
          .put("underruns",underruns.get()).put("sink_errors",sinkErrors.get()).put("track_sample_rate",trackRate.get()));
    }finally{
      try(FileOutputStream output=new FileOutputStream(result)){output.write(report.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
      if(PlaybackService.active!=null)PlaybackDeviceTest.main(()->PlaybackService.active.player.pause());
      shell("input keyevent KEYCODE_WAKEUP");activity.close();
    }
  }
}

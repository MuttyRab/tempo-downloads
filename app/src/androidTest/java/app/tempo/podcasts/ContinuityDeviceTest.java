package app.tempo.podcasts;

import static org.junit.Assert.*;
import static app.tempo.podcasts.PlaybackDeviceTest.*;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.scheduler.Requirements;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.concurrent.atomic.*;
import okhttp3.mockwebserver.*;
import org.junit.*;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
public class ContinuityDeviceTest {
  ResilienceDeviceTest fixture=new ResilienceDeviceTest();
  TempoApp app;
  @Before public void prepare() throws Exception {
    fixture.setup();app=fixture.app;
    var inst=InstrumentationRegistry.getInstrumentation();
    inst.getUiAutomation().grantRuntimePermission(app.getPackageName(),android.Manifest.permission.POST_NOTIFICATIONS);
    try(var in=inst.getContext().getAssets().open("no-seek-table.mp3")){fixture.tone=in.readAllBytes();}
    app.store.prefs.edit().remove("current").putBoolean("wifi_downloads",false).putBoolean("playback_wanted",false)
      .putBoolean("autoplay",false).putBoolean("live_updates",false).putBoolean("preload",false).commit();
  }
  static class Monitor implements Player.Listener {
    boolean started;int initial,stalls;long first=-1;
    public void onIsPlayingChanged(boolean x){
      if(x&&!started){started=true;first=PlaybackService.active.player.getCurrentPosition();}
    }
    public void onPlaybackStateChanged(int state){
      if(state==Player.STATE_BUFFERING){if(started)stalls++;else initial++;}
    }
  }
  @Test public void offline() throws Exception {
    fixture.tone=java.util.Arrays.copyOf(fixture.tone,120372);
    try(var activity=ActivityScenario.launch(MainActivity.class)){
      for(int offset:new int[]{0,6500})try(MockWebServer publisher=new MockWebServer()){
        publisher.setDispatcher(new okhttp3.mockwebserver.Dispatcher(){
          public MockResponse dispatch(RecordedRequest r){return fixture.response(r);}
        });
        publisher.start();
        Models.Episode e=fixture.fixture(publisher,"Offline "+offset);
        if(offset>0)app.store.progress(e.id,offset,15047,false);
        activity.onActivity(a->a.openEpisode(e));
        main(()->app.audio.downloads().setRequirements(new Requirements(0)));
        activity.onActivity(a->assertTrue(a.root.findViewWithTag("offline:action").performClick()));
        await("durable",150,()->app.audio.readyOffline(e,app.audio.download(e.id)));
        AtomicBoolean ready=new AtomicBoolean();
        await("Play offline",100,()->{
          activity.onActivity(a->{
            a.updatePlayback();
            android.widget.TextView v=a.root.findViewWithTag("offline:action");
            ready.set(v.isEnabled()&&"Play offline".contentEquals(v.getText())&&PlaybackService.active!=null);
          });return ready.get();
        });
        Monitor m=new Monitor();
        int count=publisher.getRequestCount();
        activity.onActivity(a->{
          PlaybackService.active.player.addListener(m);
          assertTrue(a.root.findViewWithTag("offline:action").performClick());
        });
        publisher.shutdown();
        await("end",210,()->app.store.episode(e.id).played);
        main(()->{
          var s=PlaybackService.active;
          s.player.removeListener(m);
          android.util.Log.i("TempoProof","offset="+offset+" first="+m.first+" initial="+m.initial+" stalls="+m.stalls+" service="+s.bufferEvents()+" end="+s.player.getCurrentPosition()+" requests="+count);
          assertEquals(Player.STATE_ENDED,s.player.getPlaybackState());
          assertTrue(m.started && m.first>=offset-150);
          assertEquals(0,m.stalls);
          assertFalse(s.wantsPlayback());
        });
        assertEquals(count,publisher.getRequestCount());
      }
    }
  }
  @Test public void background() throws Exception { screenOff("recover"); }
  @Test public void pauseDuringOutage() throws Exception { screenOff("pause"); }
  @Test public void timerDuringOutage() throws Exception { screenOff("sleep"); }

  @Test public void staleSocket() throws Exception { screenOff("wedged"); }
  @Test public void networkReturn() throws Exception { screenOff("radio"); }

  private void screenOff(String intent) throws Exception {
    boolean radio=intent.equals("radio"), wedged=intent.equals("wedged");
    var cm=app.getSystemService(android.net.ConnectivityManager.class);
    if(radio)await("Android network initially available",150,()->cm.getActiveNetwork()!=null);
    try(var activity=ActivityScenario.launch(MainActivity.class);
        var link=new CellularDeviceTest.Link(wedged?"wedged":"background",fixture.tone)){
      Models.Feed f=new Models.Feed();
      f.show.url="http://127.0.0.1:"+link.server.getLocalPort()+"/rss";
      f.show.title="Lab";
      Models.Episode e=new Models.Episode();
      e.id=Models.key(f.show.url);e.feed=f.show.url;e.title="Weak signal";e.show="Lab";
      e.audio=e.feed+".mp3";e.bytes=fixture.tone.length;e.duration=75000;e.mime="audio/mpeg";
      f.episodes.add(e);app.store.mergeFeed(f);
      activity.onActivity(a->a.openEpisode(e));
      activity.onActivity(a->assertTrue(CellularDeviceTest.button(a.root).performClick()));
      AtomicLong pos=new AtomicLong(-1);
      await("play",150,()->{
        main(()->{var s=PlaybackService.active;if(s!=null&&s.player.isPlaying())pos.set(s.player.getCurrentPosition());});
        return pos.get()>800;
      });
      main(()->PlaybackService.active.player.addListener(new Player.Listener(){
        public void onPlaybackStateChanged(int state){
          var p=PlaybackService.active.player;
          android.util.Log.i("TempoProof","state="+state+" pos="+p.getCurrentPosition()+" buffered="+p.getBufferedPosition()+" at="+CellularDeviceTest.now());
        }
        public void onIsPlayingChanged(boolean x){
          android.util.Log.i("TempoProof","playing="+x+" at="+CellularDeviceTest.now());
        }
      }));
      activity.moveToState(androidx.lifecycle.Lifecycle.State.CREATED);
      BackgroundDeviceTest.shell("input keyevent KEYCODE_SLEEP");
      var power=app.getSystemService(android.os.PowerManager.class);
      link.weak=true;Thread.sleep(3000);link.block=true;link.released=true;
      assertFalse(power.isInteractive());
      android.util.Log.i("TempoProof",intent+" screenOff network="+cm.getActiveNetwork());
      if(radio){
        BackgroundDeviceTest.shell("svc wifi disable");
        BackgroundDeviceTest.shell("svc data disable");
        await("Android network lost",70,()->cm.getActiveNetwork()==null);
        android.util.Log.i("TempoProof","no default network at "+CellularDeviceTest.now());
      }
      pos.set(-1);
      await("stall",180,()->{
        main(()->{var s=PlaybackService.active;if(s.wantsPlayback()&&!s.player.isPlaying()&&(s.bufferEvents()>0||s.player.getPlayerError()!=null))pos.set(s.player.getCurrentPosition());});
        return pos.get()>=0;
      });
      long stopped=pos.get(),time=CellularDeviceTest.now();
      if(radio){
        Thread.sleep(145000);
        assertFalse(power.isInteractive());
        assertNull(cm.getActiveNetwork());
        BackgroundDeviceTest.shell("svc data enable");
        BackgroundDeviceTest.shell("svc wifi enable");
        await("Android network restored",120,()->cm.getActiveNetwork()!=null);
        time=CellularDeviceTest.now();
        android.util.Log.i("TempoProof","default network back="+cm.getActiveNetwork()+" at "+time);
      }
      if(intent.equals("pause")||intent.equals("sleep")){
        main(()->{
          var s=PlaybackService.active;
          if(intent.equals("pause"))s.onGetSession(null).getPlayer().pause();
          else s.setSleep(1,false);
        });
        await("deliberate stop",100,()->!PlaybackService.active.wantsPlayback());
        link.weak=false;link.block=false;
        AtomicBoolean resumed=new AtomicBoolean();
        for(int n=0;n<20;n++){
          Thread.sleep(1000);
          main(()->{
            var s=PlaybackService.active;
            if(s.wantsPlayback()||s.player.isPlaying()||s.player.getPlayWhenReady())resumed.set(true);
          });
        }
        assertFalse(resumed.get());
        assertFalse(power.isInteractive());
        android.util.Log.i("TempoProof",intent+" held after restore at "+stopped+" requests="+link.requests);
        return;
      }
      link.restored=time;
      android.util.Log.i("TempoProof","restore="+time+" requests="+link.requests+" bytes="+link.bytes);
      link.weak=false;link.block=false;
      await("automatic recovery",wedged?85:180,()->{
        main(()->{var s=PlaybackService.active;if(s.player.isPlaying()){
          assertTrue(s.player.getCurrentPosition()>=stopped-200);
          pos.set(s.player.getCurrentPosition());
        }});
        return pos.get()>stopped+800;
      });
      assertFalse(power.isInteractive());
      android.util.Log.i("TempoProof","screen off stopped="+stopped+" resumed="+pos.get()+" recoveryToProgress="+(CellularDeviceTest.now()-time)+" requests="+link.requests+" offset="+link.lastRange);
      if(wedged||radio){
        if(wedged)assertTrue(link.requests>=3);
        main(()->{
          var s=PlaybackService.active;
          assertEquals(e.id,s.currentId());
          assertTrue(s.player.getBufferedPosition()<59000);
          s.seekTo(60000);
        });
        await("seek after recovery",100,()->{
          main(()->{var s=PlaybackService.active;if(s.player.isPlaying())pos.set(s.player.getCurrentPosition());});
          return pos.get()>60700;
        });
        android.util.Log.i("TempoProof","after recovery seek pos="+pos.get()+" offset="+link.lastRange+" requests="+link.requests);
        assertTrue(link.lastRange>450000);
      }
      main(()->PlaybackService.active.toggle());
    }finally{
      if(radio){BackgroundDeviceTest.shell("svc data enable");BackgroundDeviceTest.shell("svc wifi enable");}
      BackgroundDeviceTest.shell("input keyevent KEYCODE_WAKEUP");
      BackgroundDeviceTest.shell("wm dismiss-keyguard");
    }
  }
}

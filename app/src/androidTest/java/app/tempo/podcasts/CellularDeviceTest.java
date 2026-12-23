package app.tempo.podcasts;

import static org.junit.Assert.*;
import android.os.SystemClock;
import android.view.*;
import android.widget.TextView;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.*;
import org.junit.*;
import org.junit.runner.RunWith;

/** Run on an isolated emulator. 64 kb/s CBR without a seek table. */
@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
public class CellularDeviceTest {
  static long now() { return SystemClock.elapsedRealtime(); }
  static View button(View v) {
    if (v instanceof TextView t && t.getText().toString().startsWith("Play episode")) return t;
    if (v instanceof ViewGroup g) for (int i=0;i<g.getChildCount();i++) {
      View found=button(g.getChildAt(i));
      if (found!=null) return found;
    }
    return null;
  }

  static class Link extends Thread implements Closeable {
    final ServerSocket server;
    final String profile;
    final byte[] data;
    volatile long start,bytes,requests,lastRange; volatile long restored,firstWrite; volatile boolean weak,block,released;
    Link(String name,byte[] fixture) throws IOException {
      profile=name; data=fixture;
      server=new ServerSocket(0,5,InetAddress.getByName("127.0.0.1"));
      start();
    }
    public void close() throws IOException { server.close(); interrupt(); }
    public void run() {
      while(!server.isClosed()) try(Socket socket=server.accept()){
        BufferedReader in=new BufferedReader(new InputStreamReader(socket.getInputStream()));
        String line; int from=0;
        while((line=in.readLine())!=null&&!line.isEmpty())
          if(line.toLowerCase(java.util.Locale.US).startsWith("range: bytes="))
            from=Integer.parseInt(line.substring(13).split("-")[0]);
        requests++;lastRange=from;
        if(profile.equals("background")||profile.equals("wedged")) android.util.Log.i("TempoProof","range="+from+" time="+now()+" count="+requests);
        OutputStream out=socket.getOutputStream();
        String status=from==0?"200 OK":"206 Partial Content\r\nContent-Range: bytes "+from+"-"+(data.length-1)+"/"+data.length;
        out.write(("HTTP/1.1 "+status+"\r\nAccept-Ranges: bytes\r\nContent-Type: audio/mpeg\r\nETag: \"fixture\"\r\nConnection: close\r\nContent-Length: "+(data.length-from)+"\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        if(start==0) start=now();
        for(long tick=(now()-start)/200;from<data.length;tick++){
          long delay=start+(tick+1)*200-now();
          if(delay>0) Thread.sleep(delay);
          int n=switch(profile) {
            // TCP stays open, so a normal read timeout never fires. The publisher
            // accepts a fresh connection, but the first reconnect also wedges.
            case "wedged" -> requests<=2 && from>=112000 ? (tick%10==0?1:0) : 2600;
            case "background" -> block || (!weak && bytes>=112000 && !released) ? 0 : weak ? 600 : 2600;
            case "bursty" -> tick%40<16?4400:0;
            case "outage" -> tick>=40&&tick<90?0:2000;
            default -> 2000;
          };
          if(n==0) continue;
          n=Math.min(n,data.length-from);
          out.write(data,from,n); out.flush(); bytes+=n; from+=n;
          if(restored>0 && firstWrite==0){firstWrite=now();android.util.Log.i("TempoProof","first server write after restore="+(firstWrite-restored)+" offset="+(from-n));}
        }
      }catch(InterruptedException stop){return;}catch(IOException closed){}
    }
  }

  @Test public void profiles() throws Exception {
    TempoApp app=TempoApp.get();
    var inst=InstrumentationRegistry.getInstrumentation();
    inst.getUiAutomation().grantRuntimePermission(app.getPackageName(),android.Manifest.permission.POST_NOTIFICATIONS);
    byte[] data;
    try(InputStream in=inst.getContext().getAssets().open("no-seek-table.mp3")){data=in.readAllBytes();}
    byte[] frames=data;data=new byte[frames.length*10];
    for(int n=0;n<10;n++)System.arraycopy(frames,0,data,n*frames.length,frames.length);
    app.store.prefs.edit().remove("current").putBoolean("playback_wanted",false)
      .putBoolean("live_updates",false).putBoolean("preload",false).commit();
    try(var activity=ActivityScenario.launch(MainActivity.class)){

      for(String profile:new String[]{"steady","bursty","outage","steady2"})try(Link link=new Link(profile,data)){
        Models.Feed feed=new Models.Feed();
        feed.show.url="http://127.0.0.1:"+link.server.getLocalPort()+"/rss";
        feed.show.title="Lab";
        Models.Episode e=new Models.Episode();
        e.id=Models.key(feed.show.url+profile); e.feed=feed.show.url; e.title=profile; e.show="Lab";
        e.audio=e.feed+".mp3";e.bytes=data.length;e.duration=750000;e.mime="audio/mpeg";
        feed.episodes.add(e);app.store.mergeFeed(feed);
        activity.onActivity(a->a.openEpisode(e));
        inst.waitForIdleSync();
        class Stats implements AnalyticsListener {
          volatile long afterSeek; long cpuAtStart,seek,tap,first,stall,total,resume,ready; int stalls;
          public void onAudioPositionAdvancing(EventTime t,long ms){if(first==0){first=now();cpuAtStart=android.os.Process.getElapsedCpuTime();} else if(seek>0 && afterSeek==0) afterSeek=now();}
          public void onPlaybackStateChanged(EventTime t,int state){
            if(state==Player.STATE_READY){
              if(ready==0) ready=now();
              if(stall>0){resume=now();total+=resume-stall;stall=0;}
            }else if(state==Player.STATE_BUFFERING&&ready>0&&stall==0){stall=now();stalls++;}
          }
        }
        Stats stats=new Stats();
        activity.onActivity(a->{
          View play=button(a.root);assertNotNull(play);
          new Runnable() {
            public void run(){
              if(PlaybackService.active==null || PlaybackService.active.player==null) a.root.postDelayed(this,30);
              else PlaybackService.active.player.addAnalyticsListener(stats);
            }
          }.run();
          stats.tap=now();assertTrue(play.performClick());
        });
        AtomicLong position=new AtomicLong();
        PlaybackDeviceTest.await(profile,120,()->{
          PlaybackDeviceTest.main(()->{if(PlaybackService.active!=null&&e.id.equals(PlaybackService.active.currentId()))position.set(PlaybackService.active.player.getCurrentPosition());});
          return position.get()>=6000;
        });
        activity.onActivity(a->{
          var p=PlaybackService.active.player;
          android.util.Log.i("TempoBench",profile+" ready="+(stats.ready-stats.tap)+" audio="+(stats.first>0?stats.first-stats.tap:-1)
              +" firstRequest="+(link.start-stats.tap)+" stalls="+stats.stalls+" total="+stats.total
              +" afterRestore="+(stats.resume>0?stats.resume-link.start-18000:-1)+" bytes="+link.bytes+" requests="+link.requests
              +" position="+position.get()+" speed="+p.getPlaybackParameters().speed
              +" cpuMs="+(android.os.Process.getElapsedCpuTime()-stats.cpuAtStart)+" pssKiB="+android.os.Debug.getPss()+" buffered="+p.getBufferedPosition());
          assertTrue(p.getBufferedPosition()<580000 && p.isCurrentMediaItemSeekable());
          android.os.Bundle input=new android.os.Bundle();
          input.putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,800);
          stats.seek=now();
          assertTrue(a.seek.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(),input));
        });
        PlaybackDeviceTest.await("uncached seek",150,()->{
          PlaybackDeviceTest.main(()->position.set(PlaybackService.active.player.getCurrentPosition()));
          return position.get()>600700;
        });
        long advanced=now();
        // A delayed audio callback may arrive after the position observation.
        while(stats.afterSeek==0 && now()-advanced<10000) Thread.sleep(100);
        activity.onActivity(a->{
          var p=PlaybackService.active.player;
          android.util.Log.i("TempoBench",profile+" seekAudio="+(stats.afterSeek>0?stats.afterSeek-stats.seek:-1)+" seekToProgress="+(advanced-stats.seek)+" offset="+link.lastRange+" pos="+position.get());
          p.removeAnalyticsListener(stats);p.pause();
        });
      }
    }
  }
  private static void visible(View v) {
    android.graphics.Rect rect=new android.graphics.Rect();
    assertNotNull(v);
    assertTrue(v.toString(),v.getGlobalVisibleRect(rect));
    assertEquals(v.getWidth(),rect.width());
    assertEquals(v.getHeight(),rect.height());
    assertTrue(v.isFocusable());
    assertTrue(v.isClickable());
    assertNotNull(v.getContentDescription());
  }

  @Test public void transport() throws Exception {
    var inst=InstrumentationRegistry.getInstrumentation();
    TempoApp app=TempoApp.get();
    try(var in=inst.getContext().getAssets().open("no-seek-table.mp3")){
      LocalEpisodes.copy(app,app.store,"A long episode name for small screen checks.mp3",in);
    }
    var e=app.store.episodes("all",LocalEpisodes.FEED,null,10).get(0);
    app.store.prefs.edit().putString("current",e.id).putBoolean("playback_wanted",false).commit();
    try(var activity=ActivityScenario.launch(MainActivity.class)){
      PlaybackDeviceTest.await("service",90,()->PlaybackService.active!=null);
      activity.onActivity(a->{a.go("player");});
      inst.waitForIdleSync();
      activity.onActivity(a->{
        var config=a.getResources().getConfiguration();
        assertEquals(2f,config.fontScale,.01f);
        assertTrue(config.screenWidthDp<=214);
        visible(a.playerPlay);
        assertTrue(a.playerPlay.requestFocusFromTouch());
        assertNotNull(a.playerPlay.focusSearch(View.FOCUS_RIGHT));
        assertNotNull(a.playerPlay.focusSearch(View.FOCUS_LEFT));
        assertEquals("Play",a.playerPlay.getContentDescription());
        assertTrue(a.playerPlay.performClick());
      });
      AtomicBoolean started=new AtomicBoolean();
      PlaybackDeviceTest.await("play",90,()->{
        PlaybackDeviceTest.main(()->started.set(PlaybackService.active.player.isPlaying()));
        return started.get();
      });
      activity.onActivity(a->{a.updatePlayback();assertEquals("Pause",a.playerPlay.getContentDescription());a.go("library");});
      inst.waitForIdleSync();
      activity.onActivity(a->{
        a.updatePlayback();
        visible(a.miniPlay);
        assertTrue(a.miniPlay.requestFocusFromTouch());
        assertNotNull(a.miniPlay.focusSearch(View.FOCUS_RIGHT));
        assertEquals("Pause",a.miniPlay.getContentDescription());
        assertTrue(a.miniPlay.performClick());
        assertFalse(PlaybackService.active.wantsPlayback());
        assertEquals("Play",a.miniPlay.getContentDescription());
        assertTrue(a.mini.performClick());
      });
      inst.waitForIdleSync();
      activity.onActivity(a->{visible(a.playerPlay);assertEquals("Play",a.playerPlay.getContentDescription());});
    }
  }
}

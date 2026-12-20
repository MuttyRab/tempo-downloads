package app.tempo.podcasts;

import androidx.media3.common.C;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId;
import org.junit.Test;
import static org.junit.Assert.*;

/** Deterministic 200 ms arrival trace through the actual load control.
 * No decoder or network overhead. Counts bytes fed to a 64 kb/s CBR stream. */
public class CellularTraceTest {
  @Test public void trace() {
    for(String profile:new String[]{"stable","bursty","outage","uneven","below","earlyGap"}) {
      long[] time={0};
      PodcastLoadControl control=new PodcastLoadControl(()->time[0]);
      control.onPrepared(PlayerId.UNSET);
      control.setStreaming(true);
      MediaPeriodId period=new MediaPeriodId(profile);
      int bytes=0,position=0,first=0,stalls=0,waiting=0,resumed=0;
      long stall=C.TIME_UNSET;
      boolean playing=false;
      for(int i=0;position<60000&&i<600;i++){
        time[0]=(i+1)*200L;
        int incoming=switch(profile){
          case "bursty" -> i%40<16?4400:0;
          case "outage" -> i>=40&&i<90?0:2000;
          case "uneven" -> i%50<(i<100?12:25)?4000:0;
          case "below" -> 1360;
          case "earlyGap" -> i>=15&&i<35?0:2000;
          default -> 2000;
        };
        if(playing) {
          int elapsed=Math.min(200,bytes/8-position);
          position+=elapsed;
          if(elapsed<200){playing=false;stall=i*200L+elapsed;stalls++;waiting+=200-elapsed;}
        }else if(first>0)waiting+=200;
        bytes=Math.min(600000,bytes+incoming);
        if(!playing&&control.shouldStartPlayback(new LoadControl.Parameters(PlayerId.UNSET,
            Timeline.EMPTY,period,position*1000L,(bytes/8-position)*1000L,1f,true,
            first>0,C.TIME_UNSET,stall))){
          playing=true;
          if(first==0)first=(i+1)*200;
          else resumed=(i+1)*200;
        }
      }
      System.out.printf("%s start=%d stalls=%d total=%d afterRestore=%d bytes=%d%n",
          profile,first,stalls,waiting,profile.equals("outage")?resumed-18000:-1,bytes);
      assertTrue(position>=60000);
      if(profile.equals("stable")||profile.equals("bursty"))
        assertEquals(0,stalls);
      if(profile.equals("outage")||profile.equals("earlyGap")||profile.equals("uneven"))assertEquals(1,stalls);
    }
  }
}

package app.tempo.podcasts;

import static org.junit.Assert.*;
import android.os.SystemClock;
import java.time.Duration;
import okhttp3.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=30, application=android.app.Application.class)
public class StreamWatchTest {
  final StreamWatch watch=new StreamWatch();
  final OkHttpClient client=new OkHttpClient();
  private Call start(){
    Call c=client.newCall(new Request.Builder().url("https://example.com/episode").build());
    watch.callStart(c);
    return c;
  }
  private boolean advance(int ms,int bytes){
    ShadowSystemClock.advanceBy(Duration.ofMillis(ms));
    watch.onBytesTransferred(null,null,true,bytes);
    return watch.interruptIfStarved(SystemClock.elapsedRealtime(),15000);
  }
  @Test public void trickleCannotSuppressTimeoutAndReplacementIsIndependent(){
    Call first=start();
    for(int i=0;i<7;i++)assertFalse(advance(2000,1));
    assertTrue(advance(2000,1));
    assertTrue(first.isCanceled());
    Call second=start();
    watch.callEnd(first);
    for(int i=0;i<16;i++)assertFalse(advance(2000,80));
    assertFalse(second.isCanceled());
    assertTrue(advance(16000,1));
    assertTrue(second.isCanceled());
    watch.callEnd(second);
    assertFalse(watch.inFlight());
  }
  @Test public void noCarryoverBetweenItemsSeeksOrPauses(){
    var p=new StreamWatch.Progress();
    assertEquals(0,p.waiting(100,5000,5000));
    assertEquals(16000,p.waiting(16100,5000,5020));
    assertEquals(0,p.waiting(16300,5000,5600));
    assertEquals(0,p.waiting(16400,80000,80000));
    p.reset();
    assertEquals(0,p.waiting(86400,80000,80000));
  }
}

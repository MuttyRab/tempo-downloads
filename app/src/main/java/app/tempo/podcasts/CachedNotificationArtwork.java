package app.tempo.podcasts;

import android.graphics.*;
import android.net.Uri;
import androidx.media3.common.util.BitmapLoader;
import com.google.common.util.concurrent.*;
import java.io.IOException;

/** Notification metadata never starts a competing network request during audio preparation. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class CachedNotificationArtwork implements BitmapLoader {
  public boolean supportsMimeType(String mime) {
    return mime != null && mime.startsWith("image/");
  }

  public ListenableFuture<Bitmap> decodeBitmap(byte[] data) {
    Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
    return bitmap == null
        ? Futures.immediateFailedFuture(new IOException("Invalid artwork"))
        : Futures.immediateFuture(bitmap);
  }

  public ListenableFuture<Bitmap> loadBitmap(Uri uri) {
    Bitmap bitmap = Visuals.cachedArtwork(uri.toString());
    return bitmap == null
        ? Futures.immediateFailedFuture(new IOException("Artwork is not in memory"))
        : Futures.immediateFuture(bitmap);
  }
}

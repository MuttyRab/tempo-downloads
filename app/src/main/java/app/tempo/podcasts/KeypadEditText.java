package app.tempo.podcasts;

import android.content.Context;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.widget.EditText;

/** Fallback for a physical Back/Delete key that the active keypad IME did not consume. */
final class KeypadEditText extends EditText {
  private boolean deletingWithBack;

  KeypadEditText(Context context) {
    super(context);
  }

  @Override
  public boolean onKeyDown(int key, KeyEvent event) {
    // This runs after the IME, so TT9 keeps first access to its composing word and key map.
    boolean physicalBack =
        key == KeyEvent.KEYCODE_BACK
            && event.getDeviceId() >= 0
            && (event.getFlags() & KeyEvent.FLAG_VIRTUAL_HARD_KEY) == 0
            && (event.isFromSource(InputDevice.SOURCE_KEYBOARD)
                || event.isFromSource(InputDevice.SOURCE_DPAD));
    if (physicalBack && (deletingWithBack || length() > 0)) {
      deletingWithBack = true;
      KeyEvent delete =
          new KeyEvent(
              event.getDownTime(),
              event.getEventTime(),
              event.getAction(),
              KeyEvent.KEYCODE_DEL,
              event.getRepeatCount(),
              event.getMetaState(),
              event.getDeviceId(),
              event.getScanCode(),
              event.getFlags(),
              event.getSource());
      super.onKeyDown(KeyEvent.KEYCODE_DEL, delete);
      return true;
    }
    return super.onKeyDown(key, event);
  }

  @Override
  public boolean onKeyUp(int key, KeyEvent event) {
    if (key == KeyEvent.KEYCODE_BACK && deletingWithBack) {
      deletingWithBack = false;
      return true;
    }
    return super.onKeyUp(key, event);
  }
}

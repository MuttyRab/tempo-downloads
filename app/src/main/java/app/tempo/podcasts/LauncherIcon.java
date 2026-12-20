package app.tempo.podcasts;

import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import java.util.*;
import java.util.concurrent.*;

/** Switch launcher art without restarting the activity or interrupting the media service. */
final class LauncherIcon {
  private static final ExecutorService IO = Executors.newSingleThreadExecutor();
  private static final String[] ALIASES = {"LauncherSystem", "LauncherLight", "LauncherDark"};

  static void sync(Context context, String theme) {
    Context app = context.getApplicationContext();
    IO.execute(() -> apply(app, theme));
  }

  static void apply(Context context, String theme) {
    String selected =
        theme.equals("dark") ? ALIASES[2] : theme.equals("light") ? ALIASES[1] : ALIASES[0];
    PackageManager pm = context.getPackageManager();
    List<PackageManager.ComponentEnabledSetting> changes = new ArrayList<>();
    // Enable the destination first on Android 11; there is always a launchable component.
    List<String> ordered = new ArrayList<>(Arrays.asList(ALIASES));
    ordered.remove(selected);
    ordered.add(0, selected);
    for (String alias : ordered) {
      ComponentName name = new ComponentName(context, context.getPackageName() + "." + alias);
      int desired =
          alias.equals(selected)
              ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
              : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
      if (pm.getComponentEnabledSetting(name) == desired) continue;
      if (Build.VERSION.SDK_INT >= 33)
        changes.add(
            new PackageManager.ComponentEnabledSetting(
                name, desired, PackageManager.DONT_KILL_APP));
      else pm.setComponentEnabledSetting(name, desired, PackageManager.DONT_KILL_APP);
    }
    if (Build.VERSION.SDK_INT >= 33 && !changes.isEmpty()) pm.setComponentEnabledSettings(changes);
  }
}

package com.healthtraxk.walk;

import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;
import java.util.Locale;

/**
 * Has the app update itself as people do: by the button on its own page, from GitHub. Android then closes it, puts the new version in its place and
 * opens that one, and this waits until it is there.
 */
public class Update extends Walk {
    @Override
    String work() throws Exception {
        String before = version();
        if (!reach(List.of("Controle", "Atualizações", "Procurar"))) throw new IllegalStateException("another way leads to the updates now");
        AccessibilityNodeInfo button = until("the app to offer a new version", () -> inView("Atualizar"));
        write(ui.takeScreenshot(), "offered");
        long pressed = SystemClock.elapsedRealtime();
        click(button);
        until("the new version to open", () -> inApp() && !version().equals(before) ? this : null);
        write(ui.takeScreenshot(), "updated");
        return String.format(Locale.ROOT, "END %s, %.1f s after the press", version(), (SystemClock.elapsedRealtime() - pressed) / 1000f);
    }

    private String version() throws Exception {
        return sh("pm list packages --show-versioncode " + app).trim();
    }
}

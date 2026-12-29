package com.healthtraxk.walk;

import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Does what it is told, one step after another, and says what the screen shows meanwhile. For a trial of what the walk doesn't come to. */
public class Steps extends Hand {
    private static final int SECONDS = 40;
    private long begun;
    private int pictures;

    @Override
    String work() throws Exception {
        begun = SystemClock.elapsedRealtime();
        for (String step : given.getString("steps").split(" ;; ")) {
            String[] parts = step.split(" ", 2);
            String what = parts.length > 1 ? parts[1] : "";
            say(now() + " STEP " + step);
            switch (parts[0]) {
                case "open" -> { sh("am start -W -n " + app + "/club.touchtech.openmemeband.MainActivity"); calm(); }
                case "tap" -> click(until(what, () -> button(what)));
                case "see" -> until(what, () -> shows(what));
                case "flip" -> flip(until("a switch", this::toggle));
                case "key" -> { sh("input keyevent " + what); calm(); }
                case "sh" -> say(sh(what));
                case "shot" -> picture(what);
                case "watch" -> watch(Integer.parseInt(what));
                default -> throw new IllegalArgumentException(step);
            }
        }
        return "END " + now();
    }

    private String now() {
        return String.format("%7.1f s", (SystemClock.elapsedRealtime() - begun) / 1000f);
    }

    private void picture(String name) throws Exception {
        write(ui.takeScreenshot(), String.format("%02d-%s", pictures++, name));
    }

    /** What says exactly this comes first, then what begins with it. */
    private AccessibilityNodeInfo button(String what) {
        for (AccessibilityNodeInfo one : pressable()) if (label(one).equals(what)) return one;
        for (AccessibilityNodeInfo one : pressable()) if (label(one).startsWith(what)) return one;
        for (AccessibilityNodeInfo one : pressable()) if (label(one).contains(what)) return one;
        return null;
    }

    private AccessibilityNodeInfo shows(String what) {
        for (AccessibilityNodeInfo node : shown) if (words(node).contains(what)) return node;
        return null;
    }

    private AccessibilityNodeInfo toggle() {
        for (AccessibilityNodeInfo node : shown) if (node.isCheckable()) return node;
        return null;
    }

    private void flip(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo row = node;
        while (row != null && !row.isClickable()) row = row.getParent();
        say(now() + " flips " + words(node) + ", which is " + node.isChecked() + ": " + (row == null ? "nothing to press" : label(row)));
        if (row != null) click(row);
    }

    /** What is waited for, once it is there. Further down the page it is looked for too. */
    private <T> T until(String what, Supplier<T> there) throws Exception {
        for (long end = SystemClock.elapsedRealtime() + SECONDS * 1000; SystemClock.elapsedRealtime() < end; ) {
            calm();
            T found = there.get();
            if (found != null) return found;
            if (SystemClock.elapsedRealtime() > end - SECONDS * 750) down();
            else SystemClock.sleep(200);
        }
        picture("stopped");
        throw new IllegalStateException(now() + ": waited " + SECONDS + " s for " + what + ". On the screen: " + front() + " | " + all());
    }

    private String all() {
        StringBuilder seen = new StringBuilder();
        for (AccessibilityNodeInfo node : shown) if (node.isVisibleToUser() && !words(node).isEmpty()) seen.append(words(node)).append(" | ");
        return seen.toString();
    }

    /** Says each change of what is in front, with a picture of it, and takes one every other second besides. */
    private void watch(int seconds) throws Exception {
        String before = "";
        long pictured = 0;
        for (long end = SystemClock.elapsedRealtime() + seconds * 1000L; SystemClock.elapsedRealtime() < end; SystemClock.sleep(50)) {
            ui.clearCache();
            List<AccessibilityNodeInfo> all = new ArrayList<>();
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root != null) gather(root, all);
            shown = all;
            String says = all();
            String line = front() + " | " + (says.length() > 260 ? says.substring(0, 260) : says);
            boolean changed = !line.equals(before);
            if (changed) say(now() + " " + line);
            before = line;
            if (changed || SystemClock.elapsedRealtime() - pictured > 2000) {
                picture(String.format("at%.1f", (SystemClock.elapsedRealtime() - begun) / 1000f).replace(',', '.'));
                pictured = SystemClock.elapsedRealtime();
            }
        }
    }
}

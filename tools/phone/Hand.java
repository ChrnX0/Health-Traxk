package com.healthtraxk.walk;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Predicate;

/** What is in front on the phone, read as a screen reader reads it, and a finger on it. Each kind of work on the phone is one of these. */
abstract class Hand extends Instrumentation {
    /** How long something may take to come, as a band that the phone looks for or a file from the internet. */
    private static final int SECONDS = 90;
    /** What walk.py asked for. */
    Bundle given;
    String app;
    UiAutomation ui;
    /** Where walk.py takes from what is written for it. Null on a full phone, which has no room for it. */
    File out;
    /** What the screen shows, as of the last look at it. */
    List<AccessibilityNodeInfo> shown = new ArrayList<>();

    /** Does it, and gives back what walk.py reads last. */
    abstract String work() throws Exception;

    @Override
    public void onCreate(Bundle given) {
        super.onCreate(given);
        this.given = given;
        app = given.getString("app");
        start();
    }

    @Override
    public void onStart() {
        Bundle end = new Bundle();
        try {
            ui = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            AccessibilityServiceInfo info = ui.getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            ui.setServiceInfo(info);
            if (!"false".equals(given.getString("keep"))) {
                out = new File(getContext().getExternalFilesDir(null), "walk");
                out.mkdirs();
            }
            end.putString(REPORT_KEY_STREAMRESULT, work() + "\n");
            finish(Activity.RESULT_OK, end);
        } catch (Throwable error) {
            end.putString(REPORT_KEY_STREAMRESULT, "FAILED " + Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, end);
        }
    }

    /** Opens the app at its first page, in the language that the walk reads: one of the things to press is the language. */
    void anew() throws Exception {
        sh("cmd locale set-app-locales " + app + " --user 0 --locales pt-BR");
        sh("am start -W --activity-clear-task -n " + app + "/club.touchtech.openmemeband.MainActivity");
        calm();
    }

    void look() {
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        for (int i = 0; i < 20 && all.isEmpty(); i++) {
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root != null) gather(root, all);
            else SystemClock.sleep(100);
        }
        shown = all;
    }

    String front() {
        return shown.isEmpty() ? "nothing" : String.valueOf(shown.get(0).getPackageName());
    }

    boolean inApp() {
        return front().equals(app);
    }

    List<AccessibilityNodeInfo> pressable() {
        List<AccessibilityNodeInfo> found = new ArrayList<>();
        for (AccessibilityNodeInfo node : shown) if (node.isClickable() && node.isEnabled() && node.isVisibleToUser() && !node.isEditable()) found.add(node);
        return found;
    }

    static void gather(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> into) {
        into.add(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) gather(child, into);
        }
    }

    static String words(AccessibilityNodeInfo node) {
        return clean(node.getContentDescription() != null ? node.getContentDescription() : node.getText());
    }

    static String clean(CharSequence said) {
        return said == null ? "" : said.toString().replace('\u00A0', ' ').trim();
    }

    /** Its words, or those of what is inside it. */
    static String label(AccessibilityNodeInfo node) {
        String own = words(node);
        if (!own.isEmpty()) return own;
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < node.getChildCount() && all.length() < 80; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            String said = child == null ? "" : label(child);
            if (!said.isEmpty()) all.append(all.length() == 0 ? "" : " | ").append(said);
        }
        return all.toString();
    }

    Rect screen() {
        Rect at = new Rect();
        if (!shown.isEmpty()) shown.get(0).getBoundsInScreen(at);
        return at;
    }

    static int top(AccessibilityNodeInfo node) {
        Rect at = new Rect();
        node.getBoundsInScreen(at);
        return at.top;
    }

    /** Shows what is further down the page. */
    boolean down() throws Exception {
        AccessibilityNodeInfo best = null;
        int largest = 0;
        for (AccessibilityNodeInfo node : shown) {
            if (!node.isVisibleToUser() || !node.getActionList().contains(AccessibilityAction.ACTION_SCROLL_DOWN)) continue;
            Rect at = new Rect();
            node.getBoundsInScreen(at);
            if (at.width() * at.height() > largest) {
                largest = at.width() * at.height();
                best = node;
            }
        }
        if (best == null || !best.performAction(AccessibilityAction.ACTION_SCROLL_DOWN.getId())) return false;
        calm();
        return true;
    }

    void click(AccessibilityNodeInfo node) {
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        calm();
    }

    AccessibilityNodeInfo find(Predicate<AccessibilityNodeInfo> is) {
        for (AccessibilityNodeInfo node : shown) if (is.test(node)) return node;
        return null;
    }

    /** What is waited for, once it is there. */
    <T> T until(String what, Callable<T> there) throws Exception {
        for (long end = SystemClock.elapsedRealtime() + SECONDS * 1000; SystemClock.elapsedRealtime() < end; ) {
            calm();
            T found = there.call();
            if (found != null) return found;
            SystemClock.sleep(200);
        }
        StringBuilder seen = new StringBuilder();
        for (AccessibilityNodeInfo node : shown) if (!words(node).isEmpty()) seen.append(" | ").append(words(node));
        write(ui.takeScreenshot(), "stopped");
        throw new IllegalStateException("waited " + SECONDS + " s for " + what + ". On the screen:" + seen);
    }

    void calm() {
        SystemClock.sleep(80);
        try {
            ui.waitForIdle(150, 1500);
        } catch (java.util.concurrent.TimeoutException moving) {
            // Something on the page is moving, and goes on.
        }
        ui.clearCache();
        look();
    }

    String sh(String line) throws Exception {
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        try (InputStream from = new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(line))) {
            from.transferTo(said);
        }
        return said.toString("UTF-8");
    }

    void say(String line) {
        Log.i("walk", line);
        Bundle said = new Bundle();
        said.putString(REPORT_KEY_STREAMRESULT, line.replace('\n', ' ') + "\n");
        sendStatus(0, said);
    }

    /** A list that is written beside the pictures. */
    PrintWriter list(String name) throws Exception {
        return out == null ? new PrintWriter(Writer.nullWriter()) : new PrintWriter(new File(out, name), "UTF-8");
    }

    void write(Bitmap picture, String name) throws Exception {
        if (picture == null) return;
        if (out != null) try (FileOutputStream to = new FileOutputStream(new File(out, name + ".webp"))) {
            picture.compress(Bitmap.CompressFormat.WEBP_LOSSY, 60, to);
        }
        picture.recycle();
    }
}

package com.healthtraxk.walk;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Goes through the app as a person would who presses everything once, and says each page it opens and each time the app closes by itself. Or
 * goes straight to some pages, to show them.
 * walk.py installs both, starts it and judges what it says.
 */
public class Walk extends Instrumentation {
    /** What leads out of a page instead of further in. */
    private static final String OUT = "(?i)(voltar|back|fechar.*|close.*|alça do painel|drag handle)";
    /** What would leave the pages after it with nothing to show. */
    private static final String ERASES = "(?i).*(apagar|excluir|remover|esquecer|restaurar|desparear|redefinir|sair da conta|erase|delete|remove|forget|restore|unpair|reset|sign out).*";
    /** How a group says of itself that what is in it isn't on the page. */
    private static final String FOLDED = "(?i)(fechado|closed)";
    /** What Material calls its own windows, and that doesn't tell one from another. */
    private static final String ANY_WINDOW = "(?i)(painel|sheet|bottom sheet|caixa de diálogo|dialog|escolha o ano|pick the year)";
    /** What it calls a message that stays for some seconds over whatever is open. */
    private static final String MESSAGE = "(?i)(alerta|alert)";
    /** A day or a month, by name. */
    private static final String DATE = "(?iu)\\b(?:(?:segunda|terça|quarta|quinta|sexta)-feira|sábado|domingo|(?:mon|tues|wednes|thurs|fri|satur|sun)day"
            + "|janeiro|fevereiro|março|abril|maio|junho|julho|agosto|setembro|outubro|novembro|dezembro"
            + "|january|february|march|april|june|july|august|september|october|november|december|hoje|ontem|amanhã|today|yesterday|tomorrow"
            + "|(?:seg|ter|qua|qui|sex|sáb|dom|mon|tue|wed|thu|fri|sat|sun|jan|fev|feb|mar|abr|apr|mai|may|jun|jul|ago|aug|set|sep|out|oct|nov|dez|dec)\\b\\.?)";
    /** What it writes in a field: right where a number is asked for too. */
    private static final String TYPED = "7";
    private static final int DEEPEST = 7;
    /** Of a page: nobody knows where the app is, or it closed. */
    private static final int LOST = -1;

    private String app;
    private List<String> tabs;
    /** The ways to the pages that were asked for, when it isn't to press everything. */
    private List<String> ways;
    private long until;
    private boolean kills;
    private UiAutomation ui;
    private PrintWriter trees;
    private File out;

    /** The page in front and those under it, the tab first. */
    private final List<String> open = new ArrayList<>();
    private final Set<String> pages = new LinkedHashSet<>();
    private final Set<String> pressed = new TreeSet<>();
    /** The pages with something left to press, and the way to each. */
    private final Map<String, List<String>> unfinished = new LinkedHashMap<>();
    /** The pages on which Android has closed the app. */
    private final Set<String> survived = new LinkedHashSet<>();
    /** The name that each window had as it opened: its title leaves the screen as it scrolls. */
    private final Map<Integer, String> windows = new HashMap<>();
    private int presses, lost, closed, kept, changed, moved, notKept, lying, pairs;
    private String process = "";
    /** What the screen shows, as of the last look at it. */
    private List<AccessibilityNodeInfo> shown = new ArrayList<>();

    @Override
    public void onCreate(Bundle given) {
        super.onCreate(given);
        app = given.getString("app");
        tabs = List.of(given.getString("tabs").split(","));
        String see = given.getString("see", "").trim();
        ways = see.isEmpty() ? List.of() : List.of(see.split("\\s*;\\s*"));
        until = SystemClock.elapsedRealtime() + Integer.parseInt(given.getString("seconds", "240")) * 1000L;
        kills = "true".equals(given.getString("kills"));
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
            out = new File(getContext().getExternalFilesDir(null), "walk");
            out.mkdirs();
            trees = new PrintWriter(new File(out, "trees.txt"), "UTF-8");
            long began = SystemClock.elapsedRealtime();
            if (ways.isEmpty()) walk();
            else see();
            trees.close();
            try (PrintWriter all = new PrintWriter(new File(out, "pressed.txt"), "UTF-8")) {
                for (String one : pressed) all.println(one);
            }
            end.putString(REPORT_KEY_STREAMRESULT, String.format(Locale.ROOT, "END pages=%d lying=%d presses=%d lost=%d closed=%d kept=%d changed=%d moved=%d notkept=%d unfinished=%d seconds=%d%n",
                    pages.size(), lying, presses, lost, closed, kept, changed, moved, notKept, unfinished.size(), (SystemClock.elapsedRealtime() - began) / 1000));
            finish(Activity.RESULT_OK, end);
        } catch (Throwable error) {
            end.putString(REPORT_KEY_STREAMRESULT, "FAILED " + Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, end);
        }
    }

    private void walk() throws Exception {
        long end = until;
        for (int i = 0; i < tabs.size(); i++) {
            // Each tab has its share of what is left of the time, so that a short walk sees them all.
            until = end - (tabs.size() - 1 - i) * (end - SystemClock.elapsedRealtime()) / (tabs.size() - i);
            go(List.of(tabs.get(i)));
        }
        until = end;
        // A page that the app left in the middle, for another or because it closed, is taken up again by the way that led to it.
        for (int round = 0; round < 4 && !unfinished.isEmpty(); round++) {
            for (List<String> path : new ArrayList<>(unfinished.values())) if (left() > 0) go(path);
        }
    }

    /** Goes straight to each page that was asked for, and keeps how it is from what was pressed last to its end. */
    private void see() throws Exception {
        for (String way : ways) {
            List<String> path = List.of(way.split("\\s*>\\s*"));
            if (!reach(path)) {
                lost++;
                say("NOT SEEN: " + way);
                continue;
            }
            String here = name();
            int part = 0;
            do {
                // What the page works out by itself, as what the beats of a night say, comes some moments after it.
                still(4, 600);
                pages.add(way + " " + ++part);
                say("PAGE " + pages.size() + " " + here + ", part " + part + " <- " + way);
                keep(here, path);
            } while (part < 40 && down());
        }
    }

    /** Presses everything on the page at the end of the path, once the app has opened anew. */
    private void go(List<String> path) throws Exception {
        if (reach(path)) page(path, open.size());
    }

    /** Opens the app anew, and in it the page at the end of the path. Gives back whether it is there. */
    private boolean reach(List<String> path) throws Exception {
        if (!open(path.get(0))) {
            say("TAB not found: " + path.get(0));
            return false;
        }
        open.clear();
        open.add(name());
        for (String step : path.subList(1, path.size())) {
            AccessibilityNodeInfo node = find(step);
            if (node == null) {
                say("NOT found again: " + step + " <- " + String.join(" > ", path));
                unfinished.values().remove(path);
                return false;
            }
            click(node);
            if (gone(path) || !inApp()) return false;
            if (where() == 0) open.add(name());
        }
        return true;
    }

    private AccessibilityNodeInfo find(String what) throws Exception {
        do {
            AccessibilityNodeInfo found = inView(what);
            // The app opens with its groups folded, and the walk may have found it in one that it had opened.
            for (int i = 0; i < 12 && found == null && unfold(); i++) found = inView(what);
            if (found != null) return found;
        } while (down());
        return null;
    }

    private AccessibilityNodeInfo inView(String what) {
        for (AccessibilityNodeInfo node : pressable()) if (kind(label(node)).equals(kind(what))) return node;
        // What a row says of itself under its name changes as the walk presses things.
        for (AccessibilityNodeInfo node : pressable()) if (row(label(node)).equals(row(what))) return node;
        return null;
    }

    private boolean unfold() {
        for (AccessibilityNodeInfo node : pressable()) {
            if (node.getStateDescription() == null || !node.getStateDescription().toString().matches(FOLDED)) continue;
            click(node);
            return true;
        }
        return false;
    }

    private static String row(String label) {
        return kind(label.split(" \\| ")[0]);
    }

    /** Opens the app anew on a tab. */
    private boolean open(String tab) throws Exception {
        for (int i = 0; i < 3; i++) {
            // One of the things to press is the language.
            sh("cmd locale set-app-locales " + app + " --user 0 --locales pt-BR");
            sh("am start -W --activity-clear-task -n " + app + "/club.touchtech.openmemeband.MainActivity");
            calm();
            process = pid();
            for (int wait = 0; wait < 10; wait++) {
                for (AccessibilityNodeInfo node : shown) {
                    if (!label(node).equals(tab) || top(node) < screen().height() * 3 / 4) continue;
                    if (node.isSelected()) return true;
                    if (node.isClickable()) {
                        click(node);
                        return true;
                    }
                }
                SystemClock.sleep(500);
                calm();
            }
        }
        return false;
    }

    /**
     * Presses everything on the page in front, from top to bottom, and goes into what opens. Gives back how deep in [open] the page is that
     * is then in front: this one, or one under it when a press closed this one.
     */
    private int page(List<String> path, int depth) throws Exception {
        String here = name();
        shut(depth - 1);
        open.add(here);
        if (pages.add(here)) {
            say("PAGE " + pages.size() + " " + here + " <- " + String.join(" > ", path));
            keep(here, path);
            unfinished.put(here, path);
        }
        if (depth > DEEPEST) return depth;
        for (int down = 0; down < 40 && left() > 0; down++) {
            while (left() > 0) {
                shut(depth);
                AccessibilityNodeInfo next = next(here);
                if (next == null) break;
                List<String> further = new ArrayList<>(path);
                further.add(label(next));
                presses++;
                Log.i("walk", String.join(" > ", further));
                click(next);
                if (gone(further)) return LOST;
                int at = where();
                if (!inApp()) {
                    say("OUTSIDE " + front() + " <- " + String.join(" > ", further));
                    accept();
                } else if (at == 0) {
                    at = page(further, depth + 1);
                }
                if (at == LOST) return LOST;
                if (at == 0 || at > depth) at = back(depth);
                if (at == LOST) {
                    lost++;
                    say("LOST " + String.join(" > ", further) + " | wanted " + here + " | is " + name());
                }
                if (at != depth) return at;
            }
            if (!down()) break;
        }
        if (left() > 0) unfinished.remove(here);
        return kills && left() > 0 && survived.add(here) ? killed(here, depth, path) : depth;
    }

    /** Only the pages down to this one are open now. */
    private void shut(int depth) {
        while (open.size() > depth) open.remove(open.size() - 1);
    }

    private AccessibilityNodeInfo next(String here) {
        for (AccessibilityNodeInfo node : pressable()) {
            String what = label(node);
            if (what.isEmpty() || tabs.contains(what) || what.matches(OUT) || what.matches(ERASES)) continue;
            if (pressed.add(here + " > " + kind(what))) return node;
        }
        return null;
    }

    /** How deep the page in front is among the open ones, 0 when it isn't one of them. */
    private int where() {
        return inApp() ? open.lastIndexOf(name()) + 1 : 0;
    }

    /** Goes back to the page this deep, or to the one under it when that isn't open any more. */
    private int back(int depth) throws Exception {
        for (int i = 0; i < 6; i++) {
            int at = where();
            if (at > 0 && at <= depth) return at;
            if (atHome()) return LOST;
            String left = front() + name();
            ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            calm();
            // A page slow to go would have the next Back meant for it leave the page under it, and in the end the app.
            for (int wait = 0; wait < 5 && left.equals(front() + name()); wait++) calm();
        }
        return LOST;
    }

    /** Android closes the app while it isn't in front, as it does for want of memory, and the person comes back to it. */
    private int killed(String here, int depth, List<String> path) throws Exception {
        if (where() != depth || menu()) return depth;
        // What the last press asked for may still be on its way.
        still(1, 0);
        boolean typed = type();
        // What the last press asked for may come only now, such as the phone's own page where a file is chosen.
        if (where() != depth) return back(depth);
        List<String> had = seen();
        Map<String, Integer> stood = places();
        String began = first();
        Bitmap before = ui.takeScreenshot();
        ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
        calm();
        // It is only then, some seconds after the home screen shows, that Android has kept where the app was, and closes an app for want of memory.
        String record = "";
        for (int wait = 0; wait < 60 && !record.contains("STOPPED, kept"); wait++) {
            SystemClock.sleep(250);
            record = record();
        }
        if (!record.contains("STOPPED, kept")) say("NOT STOPPED after 15 s: " + record);
        // walk.py does it: only it may.
        say("KILL");
        for (int wait = 0; wait < 100 && pid().equals(process); wait++) SystemClock.sleep(100);
        sh("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n " + app + "/club.touchtech.openmemeband.MainActivity");
        calm();
        for (int wait = 0; wait < 30 && where() != depth; wait++) {
            SystemClock.sleep(300);
            calm();
            // For Android it is another window now, and it opens where it was, with its title perhaps out of sight.
            if (over() && first().equals(began)) windows.put(window(), here);
        }
        process = pid();
        int at = where();
        if (at == depth) {
            kept++;
            if (!compare(here, had, stood, typed, path)) both(before);
            return depth;
        }
        notKept++;
        say("NOT KEPT " + here + " | is " + name() + " <- " + String.join(" > ", path));
        both(before);
        return at > 0 ? at : LOST;
    }

    /** Waits until so many looks in a row, with so many ms between them, find the page as it was. */
    private void still(int looks, long apart) {
        List<String> before = seen();
        for (int look = 0, same = 0; look < 12 && same < looks; look++) {
            SystemClock.sleep(apart);
            calm();
            List<String> now = seen();
            same = now.equals(before) ? same + 1 : 0;
            before = now;
        }
    }

    /** Keeps how a page was that came back other than it was, and how it is now. */
    private void both(Bitmap before) throws Exception {
        String name = String.format(Locale.ROOT, "changed-%02d", ++pairs);
        write(before, name + "-before");
        write(ui.takeScreenshot(), name + "-after");
        say("  its pictures: " + name);
    }

    /** Says what of the page came back other than it was: its place, its day, what was written on it. Gives back whether it is the same. */
    private boolean compare(String here, List<String> had, Map<String, Integer> stood, boolean typed, List<String> path) {
        List<String> gone = new ArrayList<>();
        // What the page reads from storage comes some moments after it.
        for (int wait = 0, same = 0; wait < 10 && same < 3; wait++) {
            int before = gone.size();
            gone.clear();
            gone.addAll(had);
            seen().forEach(gone::remove);
            if (gone.isEmpty()) break;
            same = gone.size() == before ? same + 1 : 0;
            SystemClock.sleep(200);
            calm();
        }
        boolean forgot = typed && gone.contains(TYPED);
        if (forgot) {
            notKept++;
            say("NOT KEPT what was typed on " + here + " <- " + String.join(" > ", path));
        }
        // A time that went on or a list one row further is no other page.
        boolean other = gone.size() * 2 > had.size();
        if (other) changed++;
        int by = by(stood, places());
        // A line that is a little longer now pushes those under it down.
        boolean elsewhere = Math.abs(by) > screen().height() / 20;
        if (elsewhere) moved++;
        List<String> came = seen();
        had.forEach(came::remove);
        say((other ? "CHANGED " : elsewhere ? "MOVED " : "KEPT ") + here + " | " + (had.size() - gone.size()) + " of " + had.size() + " texts" + (elsewhere ? " | by " + by : "")
                + some(" | not: ", gone) + (other ? some(" | but: ", came) : ""));
        return !other && !elsewhere && !forgot;
    }

    /** Where each text in view stands. One that is there twice says nothing of where the page is. */
    private Map<String, Integer> places() {
        Map<String, Integer> places = new HashMap<>();
        Set<String> twice = new LinkedHashSet<>();
        for (AccessibilityNodeInfo node : shown) {
            if (node.isVisibleToUser() && !words(node).isEmpty() && places.put(words(node), top(node)) != null) twice.add(words(node));
        }
        places.keySet().removeAll(twice);
        return places;
    }

    /** By how much half of the texts, or more, are further down now than they were. */
    private static int by(Map<String, Integer> before, Map<String, Integer> now) {
        List<Integer> all = new ArrayList<>();
        before.forEach((text, top) -> { if (now.containsKey(text)) all.add(now.get(text) - top); });
        all.sort(null);
        return all.isEmpty() ? 0 : all.get(all.size() / 2);
    }

    private static String some(String title, List<String> texts) {
        return texts.isEmpty() ? "" : title + String.join("; ", texts.subList(0, Math.min(5, texts.size())));
    }

    /** Writes something in the first empty field, if the page has one that isn't for a secret: those are lost on purpose. */
    private boolean type() {
        for (AccessibilityNodeInfo node : shown) {
            if (!node.isEditable() || !node.isEnabled() || !node.isVisibleToUser() || node.isPassword()) continue;
            if (node.getText() != null && node.getText().length() > 0 && !node.isShowingHintText()) continue;
            Bundle text = new Bundle();
            text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, TYPED);
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text);
            calm();
            return seen().contains(TYPED);
        }
        return false;
    }

    /** The texts in view, as they are. */
    private List<String> seen() {
        List<String> all = new ArrayList<>();
        for (AccessibilityNodeInfo node : shown) {
            String said = node.isEditable() && node.getText() != null ? node.getText().toString() : words(node);
            if (node.isVisibleToUser() && !said.isEmpty()) all.add(said);
        }
        return all;
    }

    /** What Android knows of the app's page: in which state it is, and whether what it had to keep was kept. */
    private String record() throws Exception {
        String all = sh("dumpsys activity activities");
        Matcher mine = Pattern.compile("Hist +#\\d+: ActivityRecord\\{\\S+ \\S+ " + Pattern.quote(app) + "/.*?(?=Hist +#\\d+: |\\z)", Pattern.DOTALL).matcher(all);
        String record = mine.find() ? mine.group() : "";
        File first = new File(out, "record.txt");
        if (!first.exists()) try (PrintWriter to = new PrintWriter(first, "UTF-8")) {
            to.print(record.isEmpty() ? all : record);
        }
        Matcher state = Pattern.compile("\\bstate=(\\w+)").matcher(record);
        return (state.find() ? state.group(1) : "no record") + (record.contains("mHaveState=true") ? ", kept" : ", nothing kept");
    }

    /** Whether the app closed by itself. What it said then is in the log. */
    private boolean gone(List<String> path) throws Exception {
        String now = pid();
        if (now.equals(process)) return false;
        closed++;
        say("CLOSED " + String.join(" > ", path));
        process = now;
        return true;
    }

    private String pid() throws Exception {
        return sh("pidof " + app).trim();
    }

    private void click(AccessibilityNodeInfo node) {
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        calm();
    }

    /** Says yes to the home screen that asks whether to put a widget on it. */
    private void accept() {
        for (AccessibilityNodeInfo node : pressable()) {
            if (label(node).matches("(?i)add to home screen|add automatically|adicionar à tela inicial|adicionar automaticamente")) {
                click(node);
                return;
            }
        }
    }

    // What is in front

    private void look() {
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        for (int i = 0; i < 20 && all.isEmpty(); i++) {
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root != null) gather(root, all);
            else SystemClock.sleep(100);
        }
        shown = all;
    }

    private String front() {
        return shown.isEmpty() ? "nothing" : String.valueOf(shown.get(0).getPackageName());
    }

    private boolean inApp() {
        return front().equals(app);
    }

    /** An open menu hangs over its page. It closes with the app, and only the page is there again. */
    private boolean menu() {
        AccessibilityWindowInfo window = shown.isEmpty() ? null : shown.get(0).getWindow();
        return window != null && window.getTitle() != null && window.getTitle().toString().toLowerCase(Locale.ROOT).contains("pop-up");
    }

    private boolean atHome() {
        ResolveInfo home = getContext().getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        return home != null && front().equals(home.activityInfo.packageName);
    }

    /** What tells one page from another. What is still being drawn has no words yet, or some of the page before it: they count once they are there twice. */
    private String name() {
        String before = "";
        for (int wait = 0; wait < 12; wait++) {
            String title = title();
            if (!title.isEmpty()) return title;
            String words = first();
            if (!words.isEmpty() && words.equals(before)) {
                if (over()) windows.put(window(), words);
                return words;
            }
            before = words;
            SystemClock.sleep(150);
            ui.clearCache();
            look();
        }
        return before.isEmpty() ? "no words" : before;
    }

    /** The tab in front, the name that a screen reader says as the page opens, or the one that the window had as it opened. */
    private String title() {
        // The title of a tab leaves the page as it scrolls, and with large letters that of any page.
        for (AccessibilityNodeInfo node : shown) if (node.isSelected() && tabs.contains(label(node)) && top(node) > screen().height() * 3 / 4) return "[" + label(node) + "]";
        for (AccessibilityNodeInfo node : shown) {
            String title = clean(node.getPaneTitle());
            if (!title.isEmpty() && !title.matches(ANY_WINDOW) && !title.matches(MESSAGE)) return kind(title);
        }
        return windows.getOrDefault(window(), "");
    }

    /** The first heading in view, or the first words. What changes with the day is left out. */
    private String first() {
        for (AccessibilityNodeInfo node : shown) if (node.isHeading() && !label(node).isEmpty()) return kind(label(node));
        for (AccessibilityNodeInfo node : shown) if (!words(node).isEmpty() && !words(node).matches(OUT)) return kind(words(node));
        return "";
    }

    /** Whether what is in front is a window over a page, and not a page. */
    private boolean over() {
        for (AccessibilityNodeInfo node : shown) if (clean(node.getPaneTitle()).matches(ANY_WINDOW)) return true;
        return false;
    }

    private int window() {
        return shown.isEmpty() ? -1 : shown.get(0).getWindowId();
    }

    private List<AccessibilityNodeInfo> pressable() {
        List<AccessibilityNodeInfo> found = new ArrayList<>();
        for (AccessibilityNodeInfo node : shown) if (node.isClickable() && node.isEnabled() && node.isVisibleToUser() && !node.isEditable()) found.add(node);
        return found;
    }

    private static void gather(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> into) {
        into.add(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) gather(child, into);
        }
    }

    private static String words(AccessibilityNodeInfo node) {
        return clean(node.getContentDescription() != null ? node.getContentDescription() : node.getText());
    }

    private static String clean(CharSequence said) {
        return said == null ? "" : said.toString().replace('\u00A0', ' ').trim();
    }

    /** Its words, or those of what is inside it. */
    private static String label(AccessibilityNodeInfo node) {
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

    /** The same for two rows of one list that differ in the day and in the figures. */
    private static String kind(String words) {
        return words.replaceAll(DATE, "@")
                .replaceAll("[0-9]+([.,:][0-9]+)*", "#").replaceAll("[@#][ ,/·a-z]{0,4}(?=[@#])", "");
    }

    private Rect screen() {
        Rect at = new Rect();
        if (!shown.isEmpty()) shown.get(0).getBoundsInScreen(at);
        return at;
    }

    private static int top(AccessibilityNodeInfo node) {
        Rect at = new Rect();
        node.getBoundsInScreen(at);
        return at.top;
    }

    /** Shows what is further down the page. */
    private boolean down() throws Exception {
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

    // The rest

    private long left() {
        return until - SystemClock.elapsedRealtime();
    }

    private void calm() {
        SystemClock.sleep(80);
        try {
            ui.waitForIdle(150, 1500);
        } catch (java.util.concurrent.TimeoutException moving) {
            // Something on the page is moving, and goes on.
        }
        ui.clearCache();
        look();
    }

    private String sh(String line) throws Exception {
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        try (InputStream from = new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(line))) {
            from.transferTo(said);
        }
        return said.toString("UTF-8");
    }

    private void say(String line) {
        Log.i("walk", line);
        Bundle said = new Bundle();
        said.putString(REPORT_KEY_STREAMRESULT, line.replace('\n', ' ') + "\n");
        sendStatus(0, said);
    }

    /** Keeps how the page in front is, under the number of the last one opened: a picture, and its texts and buttons. */
    private void keep(String here, List<String> path) throws Exception {
        Bitmap picture = ui.takeScreenshot();
        if (picture != null && picture.getWidth() > picture.getHeight()) lying++;
        write(picture, String.format(Locale.ROOT, "%03d", pages.size()));
        tree(here, path);
    }

    private void write(Bitmap picture, String name) throws Exception {
        if (picture == null) return;
        try (FileOutputStream to = new FileOutputStream(new File(out, name + ".webp"))) {
            picture.compress(Bitmap.CompressFormat.WEBP_LOSSY, 60, to);
        }
        picture.recycle();
    }

    private void tree(String name, List<String> path) {
        trees.println("== " + pages.size() + " " + name + " <- " + String.join(" > ", path));
        if (!shown.isEmpty()) tree(shown.get(0), "");
        trees.flush();
    }

    private void tree(AccessibilityNodeInfo node, String indent) {
        Rect at = new Rect();
        node.getBoundsInScreen(at);
        trees.println(indent + String.valueOf(node.getClassName()).replaceAll(".*\\.", "") + " " + at.toShortString()
                + (node.isClickable() ? " press" : "") + (node.isEnabled() ? "" : " off") + (node.isCheckable() ? node.isChecked() ? " on" : " unset" : "")
                + (node.isSelected() ? " selected" : "") + (node.isHeading() ? " heading" : "") + (node.getPaneTitle() == null ? "" : " page '" + node.getPaneTitle() + "'") + (node.isEditable() ? " field" : "")
                + (node.getActionList().contains(AccessibilityAction.ACTION_SCROLL_DOWN) ? " down" : "") + " " + words(node).replace('\n', ' '));
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) tree(child, indent + " ");
        }
    }
}

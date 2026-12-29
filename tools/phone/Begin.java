package com.healthtraxk.walk;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Begins with a band as a person does: finds it by its name, pairs the phone with it, chooses it on the app's own pages, types its key and waits
 * until the app says that it is connected. The band is the one that radio.py has put on the emulator's Bluetooth.
 */
public class Begin extends Hand {
    private static final int SECONDS = 90;

    private volatile BluetoothDevice band;
    private volatile String asked = "nothing";

    @Override
    String work() throws Exception {
        String name = given.getString("band");
        pair(name);
        anew();
        press(name);
        type(given.getString("key"));
        press("Salvar e conectar");
        String connected = words(until("the app to say that it is connected", () -> find(node -> words(node).startsWith("Conectada"))));
        write(ui.takeScreenshot(), "connected");
        press("Abrir Health-Traxk");
        return "END " + band.getAddress() + " | " + connected;
    }

    private void pair(String name) throws Exception {
        BluetoothAdapter radio = getContext().getSystemService(BluetoothManager.class).getAdapter();
        BroadcastReceiver heard = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent said) {
                BluetoothDevice who = said.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
                say(said.getAction() + " | " + who + " | " + who.getName() + " | " + said.getExtras().keySet());
                if (name.equals(who.getName())) band = who;
                if (!BluetoothDevice.ACTION_PAIRING_REQUEST.equals(said.getAction())) return;
                asked = "variant " + said.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1);
                // The person's yes. Android's own window, which asks the same, is not needed any more.
                say("the phone asks: " + asked + ", and hears yes: " + who.setPairingConfirmation(true));
                abortBroadcast();
            }
        };
        IntentFilter what = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        what.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        what.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        what.addAction(BluetoothDevice.ACTION_PAIRING_REQUEST);
        what.setPriority(IntentFilter.SYSTEM_HIGH_PRIORITY - 1);
        getContext().registerReceiver(heard, what, Context.RECEIVER_EXPORTED);
        // An app may ask for a pairing, and only the phone may say yes to it.
        ui.adoptShellPermissionIdentity(Manifest.permission.BLUETOOTH_PRIVILEGED);
        try {
            for (BluetoothDevice one : radio.getBondedDevices()) if (name.equals(one.getName())) band = one;
            if (band == null) {
                say("looking for " + name + ": " + radio.startDiscovery());
                until("the phone to find " + name, () -> band);
                radio.cancelDiscovery();
                say("pairing begins: " + band.createBond());
            }
            until("the phone to be paired; it asked " + asked, () -> band.getBondState() == BluetoothDevice.BOND_BONDED ? band : null);
        } finally {
            ui.dropShellPermissionIdentity();
            getContext().unregisterReceiver(heard);
        }
        say("paired with " + band.getAddress());
    }

    private void press(String what) throws Exception {
        AccessibilityNodeInfo node = until(what, () -> {
            for (AccessibilityNodeInfo one : pressable()) if (label(one).contains(what)) return one;
            return null;
        });
        say("PRESS " + label(node));
        click(node);
    }

    private void type(String text) throws Exception {
        Bundle given = new Bundle();
        given.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        until("a field", () -> find(AccessibilityNodeInfo::isEditable)).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, given);
        calm();
    }

    private AccessibilityNodeInfo find(Predicate<AccessibilityNodeInfo> is) {
        for (AccessibilityNodeInfo node : shown) if (is.test(node)) return node;
        return null;
    }

    /** What is waited for, once it is there. */
    private <T> T until(String what, Supplier<T> there) throws Exception {
        for (long end = SystemClock.elapsedRealtime() + SECONDS * 1000; SystemClock.elapsedRealtime() < end; ) {
            calm();
            T found = there.get();
            if (found != null) return found;
            SystemClock.sleep(200);
        }
        StringBuilder seen = new StringBuilder();
        for (AccessibilityNodeInfo node : shown) if (!words(node).isEmpty()) seen.append(" | ").append(words(node));
        write(ui.takeScreenshot(), "stopped");
        throw new IllegalStateException("waited " + SECONDS + " s for " + what + ". On the screen:" + seen);
    }
}

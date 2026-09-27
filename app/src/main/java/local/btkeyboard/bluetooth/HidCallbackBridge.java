package local.btkeyboard.bluetooth;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.util.Log;

/**
 * Java override so a null device or report from the host does not trip a Kotlin
 * null-check before the listener can handle it. Every callback is caught here.
 */
public final class HidCallbackBridge extends BluetoothHidDevice.Callback {
    public interface Listener {
        void onAppStatusChanged(BluetoothDevice device, boolean registered);

        void onConnectionStateChanged(BluetoothDevice device, int state);

        void onGetReport(BluetoothDevice device, byte type, byte id, int bufferSize);

        void onSetReport(BluetoothDevice device, byte type, byte id, byte[] data);

        void onSetProtocol(BluetoothDevice device, byte protocol);

        void onInterruptData(BluetoothDevice device, byte reportId, byte[] data);

        void onVirtualCableUnplug(BluetoothDevice device);
    }

    private final Listener listener;

    public HidCallbackBridge(Listener listener) {
        this.listener = listener;
    }

    @Override
    public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean registered) {
        dispatch("onAppStatusChanged", () -> listener.onAppStatusChanged(pluggedDevice, registered));
    }

    @Override
    public void onConnectionStateChanged(BluetoothDevice device, int state) {
        dispatch("onConnectionStateChanged", () -> listener.onConnectionStateChanged(device, state));
    }

    @Override
    public void onGetReport(BluetoothDevice device, byte type, byte id, int bufferSize) {
        dispatch("onGetReport", () -> listener.onGetReport(device, type, id, bufferSize));
    }

    @Override
    public void onSetReport(BluetoothDevice device, byte type, byte id, byte[] data) {
        dispatch("onSetReport", () -> listener.onSetReport(device, type, id, data));
    }

    @Override
    public void onSetProtocol(BluetoothDevice device, byte protocol) {
        dispatch("onSetProtocol", () -> listener.onSetProtocol(device, protocol));
    }

    @Override
    public void onInterruptData(BluetoothDevice device, byte reportId, byte[] data) {
        dispatch("onInterruptData", () -> listener.onInterruptData(device, reportId, data));
    }

    @Override
    public void onVirtualCableUnplug(BluetoothDevice device) {
        dispatch("onVirtualCableUnplug", () -> listener.onVirtualCableUnplug(device));
    }

    private static void dispatch(String name, Runnable call) {
        try {
            call.run();
        } catch (Exception error) {
            Log.e("BtHidKeyboard", "callback " + name + " failed", error);
        }
    }
}

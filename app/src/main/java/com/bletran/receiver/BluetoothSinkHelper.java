package com.bletran.receiver;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.PlaybackState;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;

/**
 * Reflection bridge for Android's hidden BluetoothA2dpSink and BluetoothAvrcpController APIs.
 */
public final class BluetoothSinkHelper {

    public static final int PROFILE_A2DP_SINK = 11;
    public static final int PROFILE_AVRCP_CONTROLLER = 12;

    public static final String ACTION_SINK_CONNECTION_STATE_CHANGED =
            "android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED";
    public static final String ACTION_SINK_PLAYING_STATE_CHANGED =
            "android.bluetooth.a2dp-sink.profile.action.PLAYING_STATE_CHANGED";
    public static final String ACTION_AVRCP_TRACK_EVENT =
            "android.bluetooth.avrcp-controller.profile.action.TRACK_EVENT";
    public static final String EXTRA_METADATA =
            "android.bluetooth.avrcp-controller.profile.extra.METADATA";
    public static final String EXTRA_PLAYBACK =
            "android.bluetooth.avrcp-controller.profile.extra.PLAYBACK";

    public static final int STATE_PLAYING = 10;
    public static final int STATE_NOT_PLAYING = 11;

    public interface ProxyListener {
        void onProxiesUpdated(boolean sinkConnected, boolean avrcpConnected);
    }

    private final BluetoothAdapter adapter;
    private BluetoothProfile a2dpSinkProxy;
    private BluetoothProfile avrcpProxy;
    private ProxyListener listener;

    private final BluetoothProfile.ServiceListener serviceListener = new BluetoothProfile.ServiceListener() {
        @Override
        public void onServiceConnected(int profile, BluetoothProfile proxy) {
            if (profile == PROFILE_A2DP_SINK) {
                a2dpSinkProxy = proxy;
            } else if (profile == PROFILE_AVRCP_CONTROLLER) {
                avrcpProxy = proxy;
            }
            notifyListener();
        }

        @Override
        public void onServiceDisconnected(int profile) {
            if (profile == PROFILE_A2DP_SINK) {
                a2dpSinkProxy = null;
            } else if (profile == PROFILE_AVRCP_CONTROLLER) {
                avrcpProxy = null;
            }
            notifyListener();
        }
    };

    public BluetoothSinkHelper() {
        this.adapter = BluetoothAdapter.getDefaultAdapter();
    }

    public void bind(Context context, ProxyListener listener) {
        this.listener = listener;
        if (adapter == null || !adapter.isEnabled()) {
            notifyListener();
            return;
        }
        try {
            adapter.getProfileProxy(context.getApplicationContext(), serviceListener, PROFILE_A2DP_SINK);
            adapter.getProfileProxy(context.getApplicationContext(), serviceListener, PROFILE_AVRCP_CONTROLLER);
        } catch (Exception ignored) {
        }
    }

    public void unbind() {
        listener = null;
        if (adapter != null) {
            if (a2dpSinkProxy != null) {
                adapter.closeProfileProxy(PROFILE_A2DP_SINK, a2dpSinkProxy);
                a2dpSinkProxy = null;
            }
            if (avrcpProxy != null) {
                adapter.closeProfileProxy(PROFILE_AVRCP_CONTROLLER, avrcpProxy);
                avrcpProxy = null;
            }
        }
    }

    public boolean isSinkServiceConnected() {
        return a2dpSinkProxy != null;
    }

    public List<BluetoothDevice> getConnectedDevices() {
        if (a2dpSinkProxy == null) {
            return Collections.emptyList();
        }
        try {
            List<BluetoothDevice> devs = a2dpSinkProxy.getConnectedDevices();
            return devs != null ? devs : Collections.emptyList();
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public int getConnectionState(BluetoothDevice device) {
        if (a2dpSinkProxy == null || device == null) {
            return BluetoothProfile.STATE_DISCONNECTED;
        }
        try {
            return a2dpSinkProxy.getConnectionState(device);
        } catch (Exception e) {
            return BluetoothProfile.STATE_DISCONNECTED;
        }
    }

    public boolean connect(BluetoothDevice device) {
        return invokeDeviceAction("connect", device);
    }

    public boolean disconnect(BluetoothDevice device) {
        return invokeDeviceAction("disconnect", device);
    }

    public boolean isPlaying(BluetoothDevice device) {
        if (a2dpSinkProxy == null || device == null) {
            return false;
        }
        try {
            Method m = a2dpSinkProxy.getClass().getMethod("isA2dpPlaying", BluetoothDevice.class);
            Object res = m.invoke(a2dpSinkProxy, device);
            return res instanceof Boolean && (Boolean) res;
        } catch (Exception e) {
            return false;
        }
    }

    public MediaMetadata getMetadata(BluetoothDevice device) {
        if (avrcpProxy == null || device == null) {
            return null;
        }
        try {
            Method m = avrcpProxy.getClass().getMethod("getMetadata", BluetoothDevice.class);
            Object res = m.invoke(avrcpProxy, device);
            return res instanceof MediaMetadata ? (MediaMetadata) res : null;
        } catch (Exception e) {
            return null;
        }
    }

    public PlaybackState getPlaybackState(BluetoothDevice device) {
        if (avrcpProxy == null || device == null) {
            return null;
        }
        try {
            Method m = avrcpProxy.getClass().getMethod("getPlaybackState", BluetoothDevice.class);
            Object res = m.invoke(avrcpProxy, device);
            return res instanceof PlaybackState ? (PlaybackState) res : null;
        } catch (Exception e) {
            return null;
        }
    }

    public boolean sendPassThrough(BluetoothDevice device, String commandFieldName) {
        if (avrcpProxy == null || device == null) {
            return false;
        }
        try {
            Class<?> cls = avrcpProxy.getClass();
            int cmdId = getStaticInt(cls, commandFieldName);
            int pressed = getStaticInt(cls, "KEY_STATE_PRESSED");
            int released = getStaticInt(cls, "KEY_STATE_RELEASED");
            Method send = cls.getMethod("sendPassThroughCmd", BluetoothDevice.class, int.class, int.class);
            send.invoke(avrcpProxy, device, cmdId, pressed);
            send.invoke(avrcpProxy, device, cmdId, released);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public boolean setAlwaysDiscoverable(boolean discoverable) {
        if (adapter == null || !adapter.isEnabled()) {
            return false;
        }
        int mode = discoverable
                ? BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE
                : BluetoothAdapter.SCAN_MODE_CONNECTABLE;
        try {
            Method setScanMode = adapter.getClass().getMethod("setScanMode", int.class, int.class);
            Object res = setScanMode.invoke(adapter, mode, 0);
            return res instanceof Boolean && (Boolean) res;
        } catch (Exception e) {
            try {
                Method setScanModeSingle = adapter.getClass().getMethod("setScanMode", int.class);
                Object res = setScanModeSingle.invoke(adapter, mode);
                return res instanceof Boolean && (Boolean) res;
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    private boolean invokeDeviceAction(String methodName, BluetoothDevice device) {
        if (a2dpSinkProxy == null || device == null) {
            return false;
        }
        try {
            Method m = a2dpSinkProxy.getClass().getMethod(methodName, BluetoothDevice.class);
            Object res = m.invoke(a2dpSinkProxy, device);
            return res instanceof Boolean && (Boolean) res;
        } catch (Exception e) {
            return false;
        }
    }

    private static int getStaticInt(Class<?> cls, String name) throws Exception {
        Field f = cls.getField(name);
        return f.getInt(null);
    }

    private void notifyListener() {
        if (listener != null) {
            listener.onProxiesUpdated(a2dpSinkProxy != null, avrcpProxy != null);
        }
    }
}

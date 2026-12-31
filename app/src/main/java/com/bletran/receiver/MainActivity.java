package com.bletran.receiver;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int REQ_DISCOVERABLE = 101;
    private static final int REQ_BT_PERMISSIONS = 102;
    private static final String ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";

    private TextView tvAppVersion;

    private TextView tvModeBadge;
    private TextView tvScanMode;
    private TextView tvConnectionStatus;
    private TextView tvJackStatus;
    private TextView tvDeviceName;
    private TextView tvProgressMsg;
    private TextView tvTrackTitle;
    private TextView tvTrackArtist;
    private TextView tvVolumePct;
    private Button btnToggleMode;
    private Button btnDiscoverable;
    private SeekBar seekVolume;
    private LinearLayout layoutPairedDevices;
    private Switch swKeepAwake;
    private Switch swAutoBoot;

    private BluetoothAdapter adapter;
    private BluetoothSinkHelper sinkHelper;
    private AudioManager audioManager;
    private SharedPreferences prefs;
    private boolean isBusy = false;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                if (state == BluetoothAdapter.STATE_ON) {
                    sinkHelper.bind(MainActivity.this, (s, a) -> runOnUiThread(() -> refreshUi()));
                }
            } else if (BluetoothSinkHelper.ACTION_AVRCP_TRACK_EVENT.equals(action)) {
                MediaMetadata meta = intent.getParcelableExtra(BluetoothSinkHelper.EXTRA_METADATA);
                updateMetadataUi(meta);
                return;
            } else if (ACTION_VOLUME_CHANGED.equals(action)) {
                syncVolumeSlider();
                return;
            }
            refreshUi();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences("prefs", MODE_PRIVATE);
        adapter = BluetoothAdapter.getDefaultAdapter();
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        sinkHelper = new BluetoothSinkHelper();

        bindViews();
        setupListeners();
        syncVolumeSlider();
        ensureBluetoothPermissions();
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothAdapter.ACTION_SCAN_MODE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(BluetoothSinkHelper.ACTION_SINK_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothSinkHelper.ACTION_SINK_PLAYING_STATE_CHANGED);
        filter.addAction(BluetoothSinkHelper.ACTION_AVRCP_TRACK_EVENT);
        filter.addAction(Intent.ACTION_HEADSET_PLUG);
        filter.addAction(ACTION_VOLUME_CHANGED);
        registerReceiver(receiver, filter);

        sinkHelper.bind(this, (s, a) -> runOnUiThread(() -> {
            if (isReceiverActive()) {
                startReceiverForegroundService();
            }
            refreshUi();
        }));
        refreshUi();
    }

    @Override
    protected void onStop() {
        super.onStop();
        try {
            unregisterReceiver(receiver);
        } catch (Exception ignored) {
        }
        sinkHelper.unbind();
    }

    private void bindViews() {
        tvAppVersion = findViewById(R.id.tvAppVersion);
        tvAppVersion.setText("Version " + getAppVersionName() + " • Android 6–14");
        tvModeBadge = findViewById(R.id.tvModeBadge);
        tvScanMode = findViewById(R.id.tvScanMode);
        tvConnectionStatus = findViewById(R.id.tvConnectionStatus);
        tvJackStatus = findViewById(R.id.tvJackStatus);
        tvDeviceName = findViewById(R.id.tvDeviceName);
        tvProgressMsg = findViewById(R.id.tvProgressMsg);
        tvTrackTitle = findViewById(R.id.tvTrackTitle);
        tvTrackArtist = findViewById(R.id.tvTrackArtist);
        tvVolumePct = findViewById(R.id.tvVolumePct);
        btnToggleMode = findViewById(R.id.btnToggleMode);
        btnDiscoverable = findViewById(R.id.btnDiscoverable);
        seekVolume = findViewById(R.id.seekVolume);
        layoutPairedDevices = findViewById(R.id.layoutPairedDevices);
        swKeepAwake = findViewById(R.id.swKeepAwake);
        swAutoBoot = findViewById(R.id.swAutoBoot);

        swKeepAwake.setChecked(prefs.getBoolean("keep_awake", true));
        swAutoBoot.setChecked(prefs.getBoolean("auto_start_boot", false));
    }

    private String getAppVersionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName != null ? info.versionName : "1";
        } catch (PackageManager.NameNotFoundException e) {
            return "1";
        }
    }

    private void ensureBluetoothPermissions() {
        if (Build.VERSION.SDK_INT < 31) {
            return;
        }
        String[] perms = new String[]{
                "android.permission.BLUETOOTH_CONNECT",
                "android.permission.BLUETOOTH_SCAN",
                "android.permission.BLUETOOTH_ADVERTISE"
        };
        boolean missing = false;
        for (String perm : perms) {
            if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                missing = true;
                break;
            }
        }
        if (missing) {
            requestPermissions(perms, REQ_BT_PERMISSIONS);
        }
    }

    private void setupListeners() {
        btnToggleMode.setOnClickListener(v -> toggleReceiverMode());
        btnDiscoverable.setOnClickListener(v -> makeDiscoverable());
        findViewById(R.id.btnRename).setOnClickListener(v -> showRenameDialog());
        findViewById(R.id.btnBtSettings).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));

        findViewById(R.id.btnPrev).setOnClickListener(v -> sendMediaCommand("PASS_THRU_CMD_ID_BACKWARD"));
        findViewById(R.id.btnPlay).setOnClickListener(v -> sendMediaCommand("PASS_THRU_CMD_ID_PLAY"));
        findViewById(R.id.btnPause).setOnClickListener(v -> sendMediaCommand("PASS_THRU_CMD_ID_PAUSE"));
        findViewById(R.id.btnNext).setOnClickListener(v -> sendMediaCommand("PASS_THRU_CMD_ID_FORWARD"));

        seekVolume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && audioManager != null) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                    updateVolumeLabel(progress, seekBar.getMax());
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        swKeepAwake.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean("keep_awake", isChecked).apply();
            if (isReceiverActive()) {
                startReceiverForegroundService();
            }
        });

        swAutoBoot.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean("auto_start_boot", isChecked).apply());
    }

    private boolean isReceiverActive() {
        return A2dpSinkManager.isSinkPropEnabled() && sinkHelper.isSinkServiceConnected();
    }

    private void toggleReceiverMode() {
        if (isBusy) {
            return;
        }
        final boolean enable = !isReceiverActive();
        isBusy = true;
        btnToggleMode.setEnabled(false);
        tvProgressMsg.setVisibility(View.VISIBLE);
        tvProgressMsg.setText(enable ? "Starting Receiver Mode..." : "Restoring Normal Mode...");

        new Thread(() -> {
            A2dpSinkManager.Callback cb = new A2dpSinkManager.Callback() {
                @Override
                public void onProgress(String message) {
                    runOnUiThread(() -> tvProgressMsg.setText(message));
                }

                @Override
                public void onComplete(boolean success, String message) {
                    runOnUiThread(() -> {
                        isBusy = false;
                        btnToggleMode.setEnabled(true);
                        tvProgressMsg.setText(message);
                        if (success && enable) {
                            sinkHelper.bind(MainActivity.this, (s, a) -> runOnUiThread(() -> {
                                sinkHelper.setAlwaysDiscoverable(true);
                                startReceiverForegroundService();
                                refreshUi();
                            }));
                            startReceiverForegroundService();
                        } else if (success) {
                            stopReceiverForegroundService();
                        }
                        refreshUi();
                    });
                }
            };
            if (enable) {
                A2dpSinkManager.enableSinkMode(getApplicationContext(), cb);
            } else {
                A2dpSinkManager.restoreNormalMode(getApplicationContext(), cb);
            }
        }).start();
    }

    private void makeDiscoverable() {
        if (adapter == null || !adapter.isEnabled()) {
            Toast.makeText(this, "Enable Receiver Mode first to turn Bluetooth ON.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (sinkHelper.setAlwaysDiscoverable(true)) {
            Toast.makeText(this, "Phone is now discoverable for pairing.", Toast.LENGTH_SHORT).show();
            refreshUi();
        } else {
            Intent disc = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
            disc.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
            startActivityForResult(disc, REQ_DISCOVERABLE);
        }
    }

    private void showRenameDialog() {
        if (adapter == null) {
            return;
        }
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(adapter.getName());
        input.setSelection(input.getText().length());

        new AlertDialog.Builder(this)
                .setTitle("Bluetooth Receiver Name")
                .setMessage("Other phones will see this name when scanning:")
                .setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    String newName = input.getText().toString().trim();
                    if (!newName.isEmpty() && adapter.isEnabled()) {
                        adapter.setName(newName);
                        refreshUi();
                    } else if (!adapter.isEnabled()) {
                        Toast.makeText(this, "Turn Bluetooth ON first to rename.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void sendMediaCommand(String cmdField) {
        List<BluetoothDevice> connected = sinkHelper.getConnectedDevices();
        if (connected.isEmpty()) {
            Toast.makeText(this, "No source phone connected.", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean ok = sinkHelper.sendPassThrough(connected.get(0), cmdField);
        if (!ok) {
            Toast.makeText(this, "Remote control unavailable on connected device.", Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshUi() {
        boolean btOn = adapter != null && adapter.isEnabled();
        boolean sinkActive = isReceiverActive();

        // Mode badge
        GradientDrawable badgeBg = (GradientDrawable) tvModeBadge.getBackground();
        if (!btOn) {
            tvModeBadge.setText("Bluetooth Off");
            badgeBg.setColor(getResources().getColor(R.color.bg_card_elevated));
        } else if (sinkActive) {
            tvModeBadge.setText(R.string.mode_receiver_on);
            badgeBg.setColor(Color.parseColor("#166534"));
        } else {
            tvModeBadge.setText(R.string.mode_receiver_off);
            badgeBg.setColor(Color.parseColor("#92400E"));
        }

        btnToggleMode.setText(sinkActive ? R.string.restore_normal : R.string.enable_receiver);
        if (adapter != null) {
            String name = adapter.getName();
            tvDeviceName.setText("BT Name: " + (name != null ? name : "Unknown"));
            int scanMode = adapter.getScanMode();
            if (!btOn) {
                tvScanMode.setText("Off");
            } else if (scanMode == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE) {
                tvScanMode.setText("Discoverable");
                tvScanMode.setTextColor(getResources().getColor(R.color.accent_green));
            } else if (scanMode == BluetoothAdapter.SCAN_MODE_CONNECTABLE) {
                tvScanMode.setText("Connectable");
                tvScanMode.setTextColor(getResources().getColor(R.color.text_secondary));
            } else {
                tvScanMode.setText("Hidden");
                tvScanMode.setTextColor(getResources().getColor(R.color.text_secondary));
            }
        }

        // Connection status
        List<BluetoothDevice> connected = sinkHelper.getConnectedDevices();
        if (!btOn) {
            tvConnectionStatus.setText("Tap 'Enable BT Receiver Mode' to start");
        } else if (!sinkActive) {
            tvConnectionStatus.setText("Phone is in Normal BT mode (not acting as speaker)");
        } else if (connected.isEmpty()) {
            tvConnectionStatus.setText("Ready! Pair or connect from any phone.");
            updateMetadataUi(null);
        } else {
            BluetoothDevice dev = connected.get(0);
            String label = dev.getName() != null ? dev.getName() : dev.getAddress();
            boolean playing = sinkHelper.isPlaying(dev);
            tvConnectionStatus.setText((playing ? "Streaming Audio from: " : "Connected to: ") + label);
            updateMetadataUi(sinkHelper.getMetadata(dev));
        }

        updateJackStatus();
        refreshPairedDevices(btOn, sinkActive);
        syncVolumeSlider();
    }

    private void updateMetadataUi(MediaMetadata meta) {
        if (meta != null) {
            String title = meta.getString(MediaMetadata.METADATA_KEY_TITLE);
            String artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST);
            tvTrackTitle.setText(title != null && !title.isEmpty() ? title : "Audio Stream Active");
            tvTrackArtist.setText(artist != null && !artist.isEmpty() ? artist : "Bluetooth A2DP Sink");
        } else {
            List<BluetoothDevice> connected = sinkHelper.getConnectedDevices();
            if (connected.isEmpty()) {
                tvTrackTitle.setText("No active media stream");
                tvTrackArtist.setText("Connect another phone and play music");
            } else {
                String devName = connected.get(0).getName();
                tvTrackTitle.setText("Connected: " + (devName != null ? devName : connected.get(0).getAddress()));
                tvTrackArtist.setText("Play audio on the connected device");
            }
        }
    }

    private void updateJackStatus() {
        boolean wired = isWiredAudioConnected();
        if (wired) {
            tvJackStatus.setText("3.5 mm Audio Jack: Connected (Output routed to Woofer/AUX)");
            tvJackStatus.setTextColor(getResources().getColor(R.color.accent_green));
        } else {
            tvJackStatus.setText("3.5 mm Audio Jack: Not detected (Plug in woofer cable)");
            tvJackStatus.setTextColor(getResources().getColor(R.color.accent_amber));
        }
    }

    private boolean isWiredAudioConnected() {
        if (audioManager == null) {
            return false;
        }
        AudioDeviceInfo[] outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
        for (AudioDeviceInfo info : outputs) {
            int type = info.getType();
            if (type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                    || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                    || type == AudioDeviceInfo.TYPE_LINE_ANALOG) {
                return true;
            }
        }
        return false;
    }

    private void refreshPairedDevices(boolean btOn, boolean sinkActive) {
        layoutPairedDevices.removeAllViews();
        if (!btOn || adapter == null) {
            addInfoRow("Turn Bluetooth ON to view paired devices.");
            return;
        }
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded == null || bonded.isEmpty()) {
            addInfoRow("No paired devices yet. Tap 'Make Discoverable' and pair from your other phone.");
            return;
        }
        for (final BluetoothDevice dev : bonded) {
            int state = sinkHelper.getConnectionState(dev);
            boolean isConnected = state == BluetoothProfile.STATE_CONNECTED;
            boolean isConnecting = state == BluetoothProfile.STATE_CONNECTING;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(12, 12, 12, 12);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = 8;
            row.setLayoutParams(lp);
            row.setBackgroundResource(R.drawable.bg_button_secondary);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            textCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView tvName = new TextView(this);
            tvName.setText(dev.getName() != null ? dev.getName() : dev.getAddress());
            tvName.setTextColor(getResources().getColor(R.color.text_primary));
            tvName.setTextSize(14f);
            textCol.addView(tvName);

            TextView tvSub = new TextView(this);
            tvSub.setText(dev.getAddress());
            tvSub.setTextColor(getResources().getColor(R.color.text_secondary));
            tvSub.setTextSize(11f);
            textCol.addView(tvSub);

            TextView tvAction = new TextView(this);
            tvAction.setTextSize(12f);
            if (isConnected) {
                tvAction.setText("Connected (Tap to Disconnect)");
                tvAction.setTextColor(getResources().getColor(R.color.accent_green));
            } else if (isConnecting) {
                tvAction.setText("Connecting...");
                tvAction.setTextColor(getResources().getColor(R.color.accent_amber));
            } else {
                tvAction.setText(sinkActive ? "Connect" : "Paired");
                tvAction.setTextColor(getResources().getColor(R.color.accent));
            }

            row.addView(textCol);
            row.addView(tvAction);

            row.setOnClickListener(v -> {
                if (!sinkActive) {
                    Toast.makeText(this, "Enable BT Receiver Mode first.", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (isConnected) {
                    sinkHelper.disconnect(dev);
                } else {
                    sinkHelper.connect(dev);
                }
                refreshUi();
            });

            layoutPairedDevices.addView(row);
        }
    }

    private void addInfoRow(String message) {
        TextView tv = new TextView(this);
        tv.setText(message);
        tv.setTextColor(getResources().getColor(R.color.text_secondary));
        tv.setTextSize(13f);
        layoutPairedDevices.addView(tv);
    }

    private void syncVolumeSlider() {
        if (audioManager == null) {
            return;
        }
        int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        seekVolume.setMax(max);
        seekVolume.setProgress(cur);
        updateVolumeLabel(cur, max);
    }

    private void updateVolumeLabel(int cur, int max) {
        int pct = max > 0 ? Math.round((cur * 100f) / max) : 0;
        tvVolumePct.setText(pct + "% (" + cur + "/" + max + ")");
    }

    private void startReceiverForegroundService() {
        Intent svc = new Intent(this, ReceiverService.class);
        svc.setAction(ReceiverService.ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svc);
        } else {
            startService(svc);
        }
    }

    private void stopReceiverForegroundService() {
        Intent svc = new Intent(this, ReceiverService.class);
        svc.setAction(ReceiverService.ACTION_STOP);
        startService(svc);
    }
}

package ru.ytkab0bp.slicebeam.fragment;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import com.mrudultora.colorpicker.ColorPickerPopUp;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import ru.ytkab0bp.eventbus.EventHandler;
import ru.ytkab0bp.slicebeam.BeamServerData;
import ru.ytkab0bp.slicebeam.R;
import ru.ytkab0bp.slicebeam.SetupActivity;
import ru.ytkab0bp.slicebeam.SliceBeam;
import ru.ytkab0bp.slicebeam.components.BeamAlertDialogBuilder;
import ru.ytkab0bp.slicebeam.components.BeamColorPickerPopUp;
import ru.ytkab0bp.slicebeam.config.ConfigObject;
import ru.ytkab0bp.slicebeam.events.BeamServerDataUpdatedEvent;
import ru.ytkab0bp.slicebeam.events.CloudUserInfoUpdatedEvent;
import ru.ytkab0bp.slicebeam.recycler.PreferenceItem;
import ru.ytkab0bp.slicebeam.theme.BeamTheme;
import ru.ytkab0bp.slicebeam.theme.ThemesRepo;
import ru.ytkab0bp.slicebeam.utils.AppLocale;
import ru.ytkab0bp.slicebeam.utils.Prefs;

public class SettingsFragment extends ProfileListFragment {

    @Override
    public void onViewCreated(View v) {
        super.onViewCreated(v);
        dropdownView.setVisibility(View.GONE);
        ((View) saveButton.getParent()).setVisibility(View.GONE);
    }


    private String currentLanguageName() {
        String tag = AppLocale.getLanguageTag(getContext());
        if (tag == null || tag.isEmpty()) {
            return getContext().getString(R.string.SettingsLanguageSystem);
        }
        String name = AppLocale.displayName(tag);
        return name != null ? name : tag;
    }

    // ------------------------------------------------------------------ local server screen

    private void showEngineDialog() {
        final Context ctx = getContext();
        if (ctx == null) return;
        // The state has to be measured, not read: a dead process leaves a heartbeat behind. Probing the
        // port costs a few hundred milliseconds, so it goes on a worker thread.
        new Thread(() -> {
            final int port = ru.ytkab0bp.slicebeam.engine.EngineService.port(ctx);
            final boolean alive = ru.ytkab0bp.slicebeam.engine.EngineState.probe(port);
            final boolean stale = !alive && ru.ytkab0bp.slicebeam.engine.EngineState.isRunning(ctx);
            final String lastError = ru.ytkab0bp.slicebeam.engine.EngineState.lastError(ctx);
            ru.ytkab0bp.slicebeam.utils.ViewUtils.postOnMainThread(() -> {
                if (getContext() == null) return;
                try {
                    buildEngineScreen(ctx, port, alive, stale, lastError);
                } catch (Throwable t) {
                    new BeamAlertDialogBuilder(ctx)
                            .setTitle(R.string.EngineTitle)
                            .setMessage(t.getClass().getSimpleName() + ": " + t.getMessage())
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                }
            });
        }, "engine-state").start();
    }

    private androidx.appcompat.app.AlertDialog engineDialog;

    private int dp(int value) {
        return ru.ytkab0bp.slicebeam.utils.ViewUtils.dp(value);
    }

    private void buildEngineScreen(Context ctx, int port, boolean alive, boolean stale, String lastError) {
        final boolean running = alive;
        final List<String> addresses = ru.ytkab0bp.slicebeam.engine.EngineService.addresses();
        final String host = ru.ytkab0bp.slicebeam.engine.EngineService.localAddress();
        final String url = ru.ytkab0bp.slicebeam.engine.EngineService.url(ctx, host);

        android.widget.LinearLayout root = new android.widget.LinearLayout(ctx);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(4), dp(20), dp(4));

        android.widget.TextView state = new android.widget.TextView(ctx);
        state.setTextSize(18);
        state.setTypeface(null, android.graphics.Typeface.BOLD);
        state.setText(running ? R.string.EngineOn : (stale ? R.string.EngineStale : R.string.EngineOff));
        state.setTextColor(running
                ? ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(android.R.attr.colorAccent)
                : ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(android.R.attr.textColorPrimary));
        root.addView(state);

        if (!lastError.isEmpty()) {
            android.widget.TextView error = new android.widget.TextView(ctx);
            error.setTextSize(13);
            error.setText(ctx.getString(R.string.EngineLastError) + ": " + lastError);
            error.setTextColor(ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(R.attr.textColorNegative));
            error.setPadding(0, dp(4), 0, 0);
            root.addView(error);
        }

        android.widget.TextView network = new android.widget.TextView(ctx);
        network.setTextSize(14);
        network.setTextColor(ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(android.R.attr.textColorPrimary));
        StringBuilder networkText = new StringBuilder();
        if (addresses.isEmpty()) {
            networkText.append(ctx.getString(R.string.EngineNoAddress));
        } else {
            for (int i = 0; i < addresses.size(); i++) {
                if (i > 0) networkText.append('\n');
                networkText.append(addresses.get(i));
            }
        }
        networkText.append("\n").append(ctx.getString(R.string.EnginePortLabel)).append(": ").append(port);
        network.setText(networkText.toString());
        network.setPadding(0, dp(10), 0, 0);
        root.addView(network);

        android.widget.TextView urlView = new android.widget.TextView(ctx);
        urlView.setTextSize(13);
        urlView.setTextColor(ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(android.R.attr.textColorPrimary));
        urlView.setTextIsSelectable(true);
        urlView.setTypeface(android.graphics.Typeface.MONOSPACE);
        urlView.setText(url);
        urlView.setPadding(0, dp(10), 0, dp(6));
        root.addView(urlView);

        // The main action is one wide button; the rest is a grid of tiles (icon over label), two per row.
        root.addView(space(ctx, 12));
        root.addView(fullButton(ctx,
                ctx.getString(running ? R.string.EngineStopAction : R.string.EngineStart),
                R.drawable.power_socket_outline_28, true,
                v -> {
                    if (running) {
                        ru.ytkab0bp.slicebeam.engine.EngineService.stop(ctx);
                        scheduleRefresh(900);
                    } else {
                        requestNotificationPermission(ctx);
                        startServerWithFeedback(ctx);
                    }
                }));
        root.addView(space(ctx, 10));
        root.addView(tileRow(ctx,
                tile(ctx, ctx.getString(R.string.EngineShare), R.drawable.share_external_28,
                        v -> shareUrl(ctx, url)),
                tile(ctx, ctx.getString(R.string.EngineCopyUrl), R.drawable.arrow_down_to_square_outline_28,
                        v -> copyText(ctx, url))));
        root.addView(tileRow(ctx,
                tile(ctx, ctx.getString(R.string.EngineChangePort), R.drawable.settings_outline_28,
                        v -> showEnginePortDialog(ctx, running)),
                tile(ctx, ctx.getString(R.string.EngineRotateToken), R.drawable.sync_outline_28,
                        v -> {
                            ru.ytkab0bp.slicebeam.engine.EngineService.rotateToken(ctx);
                            if (running) {
                                startServerWithFeedback(ctx);
                            } else {
                                scheduleRefresh(200);
                            }
                        })));
        root.addView(tileRow(ctx,
                tile(ctx, ctx.getString(R.string.EngineRestart), R.drawable.refresh_outline_28,
                        v -> startServerWithFeedback(ctx)),
                tile(ctx, ctx.getString(R.string.EngineLog), R.drawable.info_outline_28,
                        v -> showEngineLog(ctx))));

        if (engineDialog != null && engineDialog.isShowing()) engineDialog.dismiss();
        engineDialog = new BeamAlertDialogBuilder(ctx)
                .setTitle(R.string.EngineTitle)
                .setView(root)
                .setPositiveButton(R.string.EngineClose, null)
                .show();
    }

    /** Starts (or restarts) and shows progress until the port answers, instead of looking frozen. */
    private void startServerWithFeedback(Context ctx) {
        ru.ytkab0bp.slicebeam.engine.EngineService.stop(ctx);
        final int port = ru.ytkab0bp.slicebeam.engine.EngineService.port(ctx);

        android.widget.LinearLayout box = new android.widget.LinearLayout(ctx);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER);
        int pad = dp(24);
        box.setPadding(pad, pad, pad, pad);
        android.widget.ProgressBar bar = new android.widget.ProgressBar(ctx);
        bar.setIndeterminate(true);
        box.addView(bar);
        android.widget.TextView label = new android.widget.TextView(ctx);
        label.setText(R.string.EngineStarting);
        label.setTextColor(ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(android.R.attr.textColorPrimary));
        label.setPadding(0, dp(12), 0, 0);
        box.addView(label);

        if (engineDialog != null && engineDialog.isShowing()) engineDialog.dismiss();
        engineDialog = new BeamAlertDialogBuilder(ctx)
                .setTitle(R.string.EngineTitle)
                .setView(box)
                .setNegativeButton(android.R.string.cancel, null)
                .show();

        new Thread(() -> {
            // Restart, then wait until something actually listens (or give up and say so).
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                    () -> ru.ytkab0bp.slicebeam.engine.EngineService.start(ctx), 600);
            boolean up = false;
            for (int i = 0; i < 30 && !up; i++) {
                try {
                    Thread.sleep(400);
                } catch (InterruptedException ignored) {
                }
                up = ru.ytkab0bp.slicebeam.engine.EngineState.probe(port);
            }
            final boolean alive = up;
            ru.ytkab0bp.slicebeam.utils.ViewUtils.postOnMainThread(() -> {
                if (getContext() == null) return;
                if (!alive) {
                    android.widget.Toast.makeText(ctx,
                            getStringSafe(ctx, R.string.EngineStartTimeout), android.widget.Toast.LENGTH_LONG).show();
                }
                showEngineDialog();
            });
        }, "engine-start").start();
    }

    private String getStringSafe(Context ctx, int res) {
        try {
            return ctx.getString(res);
        } catch (Throwable t) {
            return "";
        }
    }

    private android.view.View space(Context ctx, int heightDp) {
        android.view.View view = new android.view.View(ctx);
        view.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(heightDp)));
        return view;
    }

    private android.view.View fullButton(Context ctx, CharSequence text, int icon, boolean primary,
                                         android.view.View.OnClickListener listener) {
        android.widget.TextView button;
        if (primary) {
            ru.ytkab0bp.slicebeam.view.BeamButton beam = new ru.ytkab0bp.slicebeam.view.BeamButton(ctx);
            beam.setText(text);
            beam.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
            beam.setCompoundDrawablePadding(dp(8));
            try {
                beam.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(
                        ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(R.attr.textColorOnAccent)));
            } catch (Throwable ignored) {
            }
            button = beam;
        } else {
            com.google.android.material.button.MaterialButton material =
                    new com.google.android.material.button.MaterialButton(ctx);
            material.setText(text);
            material.setAllCaps(false);
            material.setTextSize(14);
            material.setTextColor(ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(android.R.attr.textColorPrimary));
            material.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            material.setStrokeWidth(dp(1));
            material.setStrokeColor(android.content.res.ColorStateList.valueOf(
                    ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(R.attr.dividerColor)));
            material.setInsetTop(0);
            material.setInsetBottom(0);
            material.setIconResource(icon);
            material.setIconGravity(com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START);
            material.setIconPadding(dp(10));
            material.setIconSize(dp(18));
            try {
                material.setIconTint(android.content.res.ColorStateList.valueOf(
                        ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(android.R.attr.textColorPrimary)));
            } catch (Throwable ignored) {
            }
            button = material;
        }
        button.setGravity(android.view.Gravity.CENTER_VERTICAL);
        button.setPadding(dp(16), 0, dp(16), 0);
        button.setOnClickListener(listener);
        button.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        return button;
    }

    /** A square-ish action: icon on top, label below. Two of them share a row. */
    private android.view.View tile(Context ctx, CharSequence text, int icon, android.view.View.OnClickListener listener) {
        android.widget.LinearLayout tile = new android.widget.LinearLayout(ctx);
        tile.setOrientation(android.widget.LinearLayout.VERTICAL);
        tile.setGravity(android.view.Gravity.CENTER);
        tile.setPadding(dp(8), dp(14), dp(8), dp(12));
        tile.setClickable(true);
        tile.setFocusable(true);

        int ink = ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(android.R.attr.textColorPrimary);
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(android.graphics.Color.argb(18, android.graphics.Color.red(ink),
                android.graphics.Color.green(ink), android.graphics.Color.blue(ink)));
        shape.setCornerRadius(dp(14));
        shape.setStroke(dp(1), ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(R.attr.dividerColor));
        tile.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(android.graphics.Color.argb(48,
                        android.graphics.Color.red(ink), android.graphics.Color.green(ink),
                        android.graphics.Color.blue(ink))), shape, null));

        android.widget.ImageView image = new android.widget.ImageView(ctx);
        image.setImageResource(icon);
        try {
            image.setImageTintList(android.content.res.ColorStateList.valueOf(ink));
        } catch (Throwable ignored) {
        }
        tile.addView(image, new android.widget.LinearLayout.LayoutParams(dp(28), dp(28)));

        android.widget.TextView label = new android.widget.TextView(ctx);
        label.setText(text);
        label.setTextSize(13);
        label.setTextColor(ink);
        label.setGravity(android.view.Gravity.CENTER);
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setPadding(0, dp(8), 0, 0);
        tile.addView(label, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));

        tile.setOnClickListener(listener);
        return tile;
    }

    private android.view.View tileRow(Context ctx, android.view.View left, android.view.View right) {
        android.widget.LinearLayout row = new android.widget.LinearLayout(ctx);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setWeightSum(2);
        android.widget.LinearLayout.LayoutParams leftParams = new android.widget.LinearLayout.LayoutParams(
                0, dp(88), 1f);
        leftParams.setMargins(0, dp(5), dp(5), dp(5));
        android.widget.LinearLayout.LayoutParams rightParams = new android.widget.LinearLayout.LayoutParams(
                0, dp(88), 1f);
        rightParams.setMargins(dp(5), dp(5), 0, dp(5));
        row.addView(left, leftParams);
        row.addView(right, rightParams);
        return row;
    }

    private void scheduleRefresh(long delayMs) {
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (getContext() != null) showEngineDialog();
        }, delayMs);
    }

    private android.widget.LinearLayout.LayoutParams weightParams(float weight) {
        return new android.widget.LinearLayout.LayoutParams(0, dp(46), weight);
    }

    private android.view.View spacer(Context ctx) {
        android.view.View view = new android.view.View(ctx);
        view.setLayoutParams(new android.widget.LinearLayout.LayoutParams(dp(8), dp(1)));
        return view;
    }

    private android.widget.TextView primaryButton(Context ctx, CharSequence text, int icon,
                                                  android.view.View.OnClickListener listener) {
        ru.ytkab0bp.slicebeam.view.BeamButton button = new ru.ytkab0bp.slicebeam.view.BeamButton(ctx);
        button.setText(text);
        button.setOnClickListener(listener);
        if (icon != 0) {
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
            button.setCompoundDrawablePadding(dp(8));
            try {
                button.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(
                        ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(R.attr.textColorOnAccent)));
            } catch (Throwable ignored) {
            }
        }
        button.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(46)));
        return button;
    }

    /** Outlined button with an icon: a plain text view reads as a label, not as something to press. */
    private android.widget.TextView secondaryButton(Context ctx, CharSequence text, int icon,
                                                    android.view.View.OnClickListener listener) {
        com.google.android.material.button.MaterialButton button =
                new com.google.android.material.button.MaterialButton(ctx);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setTextColor(ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(android.R.attr.textColorPrimary));
        button.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        button.setStrokeWidth(dp(1));
        button.setStrokeColor(android.content.res.ColorStateList.valueOf(
                ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(R.attr.dividerColor)));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        if (icon != 0) {
            button.setIconResource(icon);
            button.setIconGravity(com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START);
            button.setIconPadding(dp(6));
            button.setIconSize(dp(18));
            try {
                button.setIconTint(android.content.res.ColorStateList.valueOf(
                        ru.ytkab0bp.slicebeam.theme.ThemesRepo.getColor(android.R.attr.textColorPrimary)));
            } catch (Throwable ignored) {
            }
        }
        button.setOnClickListener(listener);
        button.setLayoutParams(new android.widget.LinearLayout.LayoutParams(0, dp(46), 1f));
        return button;
    }

    private void shareUrl(Context ctx, String url) {
        try {
            android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(android.content.Intent.EXTRA_SUBJECT, ctx.getString(R.string.EngineTitle));
            send.putExtra(android.content.Intent.EXTRA_TEXT,
                    ctx.getString(R.string.EngineShareText, url));
            ctx.startActivity(android.content.Intent.createChooser(send,
                    ctx.getString(R.string.EngineShare)));
        } catch (Throwable t) {
            android.widget.Toast.makeText(ctx, t.getClass().getSimpleName(),
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void copyText(Context ctx, String text) {
        android.content.ClipboardManager clipboard =
                (android.content.ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("OrcaMobile", text));
        android.widget.Toast.makeText(ctx, R.string.EngineCopied, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void requestNotificationPermission(Context ctx) {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        try {
            if (androidx.core.content.ContextCompat.checkSelfPermission(ctx,
                    android.Manifest.permission.POST_NOTIFICATIONS)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return;
            }
            if (ctx instanceof Activity) {
                androidx.core.app.ActivityCompat.requestPermissions((Activity) ctx,
                        new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 0x0CA3);
            }
        } catch (Throwable ignored) {
        }
    }

    private void showEnginePortDialog(Context ctx, boolean running) {
        android.widget.FrameLayout wrapper = new android.widget.FrameLayout(ctx);
        wrapper.setPadding(dp(20), dp(8), dp(20), 0);
        final android.widget.EditText input = new android.widget.EditText(ctx);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(ru.ytkab0bp.slicebeam.engine.EngineService.port(ctx)));
        input.setSelectAllOnFocus(true);
        wrapper.addView(input);

        new BeamAlertDialogBuilder(ctx)
                .setTitle(R.string.EnginePortTitle)
                .setMessage(R.string.EnginePortHint)
                .setView(wrapper)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    int port;
                    try {
                        port = Integer.parseInt(input.getText().toString().trim());
                    } catch (NumberFormatException e) {
                        android.widget.Toast.makeText(ctx, R.string.EnginePortBad,
                                android.widget.Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (port < 1024 || port > 65535) {
                        android.widget.Toast.makeText(ctx, R.string.EnginePortBad,
                                android.widget.Toast.LENGTH_LONG).show();
                        return;
                    }
                    ru.ytkab0bp.slicebeam.engine.EngineService.setPort(ctx, port);
                    restartEngineIfRunning(ctx, running);
                    scheduleRefresh(2500);
                })
                .show();
    }

    private void showEngineLog(Context ctx) {
        String exit = ru.ytkab0bp.slicebeam.engine.EngineLog.lastExitReason(ctx);
        String log = readTextFile(ru.ytkab0bp.slicebeam.engine.EngineLog.file(ctx));
        StringBuilder text = new StringBuilder();
        text.append(ru.ytkab0bp.slicebeam.engine.EngineState.lastState(ctx));
        String lastError = ru.ytkab0bp.slicebeam.engine.EngineState.lastError(ctx);
        if (!lastError.isEmpty()) text.append(" · ").append(lastError);
        text.append('\n');
        if (!exit.isEmpty()) text.append("exit: ").append(exit).append('\n');
        text.append('\n').append(log.isEmpty() ? "(empty)" : log);

        android.widget.TextView view = new android.widget.TextView(ctx);
        view.setTextSize(11);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        view.setText(text.toString());
        android.widget.ScrollView scroll = new android.widget.ScrollView(ctx);
        scroll.addView(view);
        scroll.setPadding(dp(16), dp(8), dp(16), 0);

        new BeamAlertDialogBuilder(ctx)
                .setTitle(R.string.EngineLog)
                .setView(scroll)
                .setNeutralButton(R.string.EngineCopyLog,
                        (dialog, which) -> copyText(ctx, text.toString()))
                .setPositiveButton(R.string.EngineClose, null)
                .show();
    }

    private String readTextFile(java.io.File file) {
        if (file == null || !file.isFile()) return "";
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            byte[] buffer = new byte[(int) Math.min(file.length(), 64 * 1024)];
            int read = in.read(buffer);
            return read <= 0 ? "" : new String(buffer, 0, read, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    /** The running server keeps the old port and token until it is recreated. */
    private void restartEngineIfRunning(Context ctx, boolean running) {
        if (!running) return;
        ru.ytkab0bp.slicebeam.engine.EngineService.stop(ctx);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                () -> ru.ytkab0bp.slicebeam.engine.EngineService.start(ctx), 800);
    }

    @Override
    protected List<OptionElement> getConfigItems() {
        return Arrays.asList(
                BeamServerData.isCloudAvailable() ? new OptionElement(SPECIAL_TYPE_CLOUD_HEADER).setOnClick(() -> {
                    Activity act = (Activity) getContext();
                    act.startActivity(new Intent(act, SetupActivity.class).putExtra(SetupActivity.EXTRA_CLOUD_PROFILE, true));
                }) : null,
                new OptionElement(R.drawable.paint_roller_outline_28, getContext().getString(R.string.SettingsInterface)),
                new OptionElement(new PreferenceItem().setTitle(getContext().getString(R.string.SettingsInterfaceTheme)).setValueProvider(() -> getContext().getString(Prefs.getThemeMode().title)).setOnClickListener(v -> {
                    String[] items = new String[Prefs.ThemeMode.values().length];
                    for (int i = 0; i < items.length; i++) {
                        items[i] = getContext().getString(Prefs.ThemeMode.values()[i].title);
                    }
                    new BeamAlertDialogBuilder(getContext())
                            .setTitle(R.string.SettingsInterfaceTheme)
                            .setSingleChoiceItems(items, Prefs.getThemeMode().ordinal(), (dialog, which) -> {
                                boolean activity = getContext() instanceof Activity;
                                if (activity) {
                                    Activity act = (Activity) getContext();
                                    ViewGroup decorView = (ViewGroup) act.getWindow().getDecorView();
                                    Bitmap bm = Bitmap.createBitmap(decorView.getWidth(), decorView.getHeight(), Bitmap.Config.ARGB_8888);
                                    Canvas c = new Canvas(bm);
                                    decorView.draw(c);

                                    ImageView overlay = new ImageView(act);
                                    overlay.setImageBitmap(bm);
                                    decorView.addView(overlay);

                                    ValueAnimator anim = ValueAnimator.ofFloat(1, 0).setDuration(250);
                                    anim.addUpdateListener(animation -> overlay.setAlpha((float) animation.getAnimatedValue()));
                                    anim.addListener(new AnimatorListenerAdapter() {
                                        @Override
                                        public void onAnimationEnd(Animator animation) {
                                            decorView.removeView(overlay);
                                            bm.recycle();
                                        }
                                    });
                                    anim.start();
                                }
                                Prefs.setThemeMode(which);
                                if (activity) {
                                    ThemesRepo.invalidate((Activity) getContext());
                                }
                                dialog.dismiss();
                            })
                            .show();
                })),
                new OptionElement(new PreferenceItem()
                        .setTitle(getContext().getString(R.string.SettingsLanguage))
                        .setSubtitle(getContext().getString(R.string.SettingsLanguageDescription))
                        .setValueProvider(this::currentLanguageName)
                        .setOnClickListener(v -> {
                            final String[] tags = {AppLocale.SYSTEM, AppLocale.ENGLISH, AppLocale.SPANISH, AppLocale.RUSSIAN};
                            final String[] items = {
                                    getContext().getString(R.string.SettingsLanguageSystem),
                                    "English",
                                    "Español",
                                    "Русский"
                            };
                            String current = AppLocale.getLanguageTag(getContext());
                            int selected = 0;
                            for (int i = 0; i < tags.length; i++) {
                                if (tags[i].equals(current)) selected = i;
                            }
                            new BeamAlertDialogBuilder(getContext())
                                    .setTitle(R.string.SettingsLanguage)
                                    .setSingleChoiceItems(items, selected, (dialog, which) -> {
                                        dialog.dismiss();
                                        AppLocale.setLanguage(getContext(), tags[which]);
                                    })
                                    .show();
                        })),
                new OptionElement(new PreferenceItem().setTitle(getContext().getString(R.string.SettingsInterfaceColor)).setValueProvider(() -> "#" + String.format("%08X", Prefs.getAccentColor())).setOnClickListener(v -> {
                    new BeamColorPickerPopUp(getContext())
                            .setDialogTitle(getContext().getString(R.string.SettingsInterfaceColor))
                            .setDefaultColor(Prefs.getAccentColor())
                            .setShowAlpha(false)
                            .setOnPickColorListener(new ColorPickerPopUp.OnPickColorListener() {
                                @Override
                                public void onColorPicked(int color) {
                                    Prefs.setAccentColor(color);
                                    onChanged();
                                }

                                @Override
                                public void onCancel() {
                                    Prefs.setAccentColor(SetupActivity.AccentColors.DEFAULT.color);
                                    onChanged();
                                }
                                
                                void onChanged() {
                                    BeamTheme.LIGHT.colors.put(android.R.attr.colorAccent, Prefs.getAccentColor());
                                    BeamTheme.DARK.colors.put(android.R.attr.colorAccent, Prefs.getAccentColor());
                                    ThemesRepo.invalidate((Activity) getContext());
                                    recyclerView.getAdapter().notifyItemChanged(2 - (BeamServerData.isCloudAvailable() ? 0 : 1));
                                }
                            })
                            .setNegativeButtonText(getContext().getString(R.string.SettingsInterfaceColorReset))
                            .show();
                })),
                new OptionElement(new PreferenceItem().setTitle(getContext().getString(R.string.SettingsInterfaceResolutionScale)).setSubtitle(getContext().getString(R.string.SettingsInterfaceResolutionScaleDescription)).setValueProvider(() -> (int) (Prefs.getRenderScale() * 100) + "%").setOnClickListener(v -> {
                    float[] variants = {1, 0.9f, 0.8f, 0.7f, 0.6f, 0.5f};
                    String[] items = new String[variants.length];
                    int j = 0;
                    for (int i = 0; i < variants.length; i++) {
                        items[i] = (int) (variants[i] * 100) + "%";
                        if (variants[i] == Prefs.getRenderScale()) {
                            j = i;
                        }
                    }

                    new BeamAlertDialogBuilder(getContext())
                            .setTitle(R.string.SettingsInterfaceResolutionScale)
                            .setSingleChoiceItems(items, j, (dialog, which) -> {
                                Prefs.setRenderScale(variants[which]);
                                dialog.dismiss();
                                // I'm too lazy to calculate real position for now
                                recyclerView.getAdapter().notifyItemChanged(4 - (BeamServerData.isCloudAvailable() ? 0 : 1));
                            })
                            .show();
                })),
                new OptionElement(R.drawable.printer_outline_28, getContext().getString(R.string.SettingsAddPrinter)).setOnClick(() -> {
                    Activity act = (Activity) getContext();
                    act.startActivity(new Intent(act, SetupActivity.class).putExtra(SetupActivity.EXTRA_ADD_PRINTER, true));
                }),
                new OptionElement(R.drawable.printer_outline_28,
                        getContext().getString(R.string.SettingsEngine)).setOnClick(this::showEngineDialog),
                new OptionElement(R.drawable.info_outline_28, getContext().getString(R.string.SettingsAbout)).setOnClick(() -> {
                    Activity act = (Activity) getContext();
                    act.startActivity(new Intent(act, SetupActivity.class).putExtra(SetupActivity.EXTRA_ABOUT, true));
                }),
                null,
                BeamServerData.isBoostyAvailable() ? new OptionElement(R.drawable.boosty, getContext().getString(R.string.SettingsBoosty)).setColor(R.attr.boostyColorTop, true).setOnClick(() -> {
                    Activity act = (Activity) getContext();
                    act.startActivity(new Intent(act, SetupActivity.class).putExtra(SetupActivity.EXTRA_BOOSTY_ONLY, true));
                }) : null,
                null,
                new OptionElement(R.drawable.refresh_outline_28, getContext().getString(R.string.SettingsResetToDefault)).setColor(R.attr.textColorNegative, false).setOnClick(() -> {
                    Context ctx = getContext();
                    if (ctx instanceof Activity) {
                        Activity act = (Activity) ctx;
                        new BeamAlertDialogBuilder(getContext())
                                .setTitle(R.string.SettingsResetToDefaultTitle)
                                .setMessage(R.string.SettingsResetToDefaultDescription)
                                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                                    SliceBeam.getConfigFile().delete();
                                    SliceBeam.CONFIG = null;
                                    Prefs.getPrefs().edit().clear().apply();
                                    Prefs.setLastCommit();
                                    act.startActivity(new Intent(act, SetupActivity.class));
                                    act.finish();
                                })
                                .setNegativeButton(android.R.string.cancel, null).
                                show();
                    }
                })
        );
    }

    @EventHandler(runOnMainThread = true)
    public void onDataUpdated(BeamServerDataUpdatedEvent e) {
        setConfigItems(getConfigItems());
    }

    @EventHandler(runOnMainThread = true)
    public void onUserInfoUpdated(CloudUserInfoUpdatedEvent e) {
        if (BeamServerData.isCloudAvailable()) {
            recyclerView.getAdapter().notifyItemChanged(0);
        }
    }

    @Override
    protected void cloneCurrentProfile() {}

    @Override
    protected void deleteCurrentProfile() {}

    @Override
    protected void onApplyConfig(String title) {}

    @Override
    protected void onResetConfig() {}

    @Override
    protected ConfigObject getCurrentConfig() {
        return null;
    }

    @Override
    protected int getTitle() {
        return 0;
    }

    @Override
    protected void selectItem(ProfileListItem item) {}

    @Override
    protected List<ProfileListItem> getItems(boolean filter) {
        return Collections.emptyList();
    }
}

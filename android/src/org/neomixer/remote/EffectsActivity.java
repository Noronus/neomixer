package org.neomixer.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The EQ and the effects of one strip, as the mixer's effects window has them: a card each, in
 * the order the audio goes through them. Every change is sent right away.
 */
public final class EffectsActivity extends Activity implements Link.Listener {
    private static final String EXTRA_TYPE = "type";
    private static final String EXTRA_ID = "id";
    /** For this long after a change here, what the mixer reports may still be from before it. */
    private static final long SETTLE_MS = 800;

    private static final String[] FILTER_TYPES = {"peak", "lowshelf", "highshelf", "lowpass", "highpass", "notch"};
    private static final int[] FILTER_LABELS = {
        R.string.type_peak, R.string.type_lowshelf, R.string.type_highshelf,
        R.string.type_lowpass, R.string.type_highpass, R.string.type_notch,
    };

    static void open(Context context, MixerState.Strip strip) {
        context.startActivity(new Intent(context, EffectsActivity.class)
                .putExtra(EXTRA_TYPE, strip.type).putExtra(EXTRA_ID, strip.id));
    }

    private Link link;
    private String type;
    private String id;
    private MixerState.Strip strip;
    /** What this screen shows and changes: the strip's "fx", a copy of its own */
    private JSONObject fx;
    private long edited;
    private boolean syncing;
    private String builtFor = "";

    private TextView title;
    private LinearLayout content;
    /** Show what is in "fx" */
    private final List<Runnable> refreshers = new ArrayList<>();

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        link = Link.get(this);
        type = getIntent().getStringExtra(EXTRA_TYPE);
        id = getIntent().getStringExtra(EXTRA_ID);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), dp(8), dp(16), dp(8));
        TextView back = Ui.text(this, 26, Ui.DIM, true);
        back.setText("‹");
        back.setGravity(Gravity.CENTER);
        back.setContentDescription(getString(R.string.back));
        back.setOnClickListener(view -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        title = Ui.text(this, 19, Ui.TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        root.addView(header);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), dp(4), dp(12), dp(24));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(Ui.BG);
        screen.setOnApplyWindowInsetsListener(EffectsActivity::keepClearOfBars);
        screen.addView(root);
        setContentView(screen);
    }

    @SuppressWarnings("deprecation")  // the only way there is before Android 11
    private static WindowInsets keepClearOfBars(View view, WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
        } else {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
        }
        return insets;
    }

    @Override
    protected void onStart() {
        super.onStart();
        link.addListener(this);
        link.acquire(this);
        onState(link.state);
    }

    @Override
    protected void onStop() {
        link.removeListener(this);
        link.release(this);
        super.onStop();
    }

    @Override
    public void onLinkChanged() {
        onState(link.state);
    }

    @Override
    public void onState(MixerState state) {
        MixerState.Strip current = state == null || link.status != Link.Status.CONNECTED ? null : state.strip(type, id);
        if (current == null || !state.full) {
            showMessage(current == null ? R.string.strip_gone : R.string.old_mixer);
            return;
        }
        strip = current;
        title.setText(getString(R.string.fx_title, current.name));

        // The mixer's EQ has as many bands as it has; built anew only when that changes
        String shape = String.valueOf(bands(current.fx).length()) + state.loudness + state.eqPresets + state.fxPresets;
        boolean fresh = !shape.equals(builtFor);
        if (fresh || SystemClock.uptimeMillis() - edited > SETTLE_MS) {
            fx = copy(current.fx);
        }
        if (fresh) {
            builtFor = shape;
            build(state);
        }
        refresh();
    }

    private void showMessage(int text) {
        builtFor = "";
        refreshers.clear();
        content.removeAllViews();
        TextView message = Ui.text(this, 14, Ui.DIM, false);
        message.setText(text);
        message.setGravity(Gravity.CENTER);
        content.addView(message, margins(matchWrap(), 16, 40, 16, 16));
    }

    private void refresh() {
        syncing = true;
        for (Runnable refresher : refreshers) {
            refresher.run();
        }
        syncing = false;
    }

    //
    // The model, as JSON
    //
    private static JSONObject copy(JSONObject json) {
        try {
            return new JSONObject(json.toString());
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static JSONArray bands(JSONObject fx) {
        JSONObject eq = fx.optJSONObject("eq");
        JSONArray bands = eq == null ? null : eq.optJSONArray("bands");
        return bands == null ? new JSONArray() : bands;
    }

    private JSONObject eq() {
        JSONObject eq = fx.optJSONObject("eq");
        if (eq == null) {
            eq = new JSONObject();
            put(fx, "eq", eq);
        }
        return eq;
    }

    private JSONObject effect(String name) {
        JSONObject effects = fx.optJSONObject("effects");
        if (effects == null) {
            effects = new JSONObject();
            put(fx, "effects", effects);
        }
        JSONObject effect = effects.optJSONObject(name);
        if (effect == null) {
            effect = new JSONObject();
            put(effects, name, effect);
        }
        return effect;
    }

    private static void put(JSONObject json, String key, Object value) {
        try {
            json.put(key, value);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
    }

    //
    // Sending
    //
    private void sendEq(boolean leavesPreset) {
        if (leavesPreset) {
            put(eq(), "preset", "");
        }
        edited = SystemClock.uptimeMillis();
        link.setFx(strip, "eq", copy(eq()));
    }

    private void sendEffects() {
        edited = SystemClock.uptimeMillis();
        link.setFx(strip, "effects", copy(fx.optJSONObject("effects")));
    }

    private void sendBypass(boolean bypass) {
        put(fx, "bypass", bypass);
        edited = SystemClock.uptimeMillis();
        link.setFx(strip, "bypass", bypass);
    }

    //
    // Building
    //
    private void build(MixerState state) {
        refreshers.clear();
        content.removeAllViews();

        LinearLayout top = card();
        Switch master = new Switch(this);
        master.setText(R.string.fx_master);
        master.setTextColor(Ui.TEXT);
        master.setTextSize(16);
        master.setOnCheckedChangeListener((view, on) -> {
            if (!syncing) {
                sendBypass(!on);
            }
        });
        refreshers.add(() -> master.setChecked(!fx.optBoolean("bypass")));
        top.addView(master, matchWrap());
        top.addView(presets(state.fxPresets, name -> {
            edited = 0;
            link.applyPreset(strip, "effects", name);
        }), margins(matchWrap(), 0, 8, 0, 0));
        content.addView(top, margins(matchWrap(), 0, 0, 0, 10));

        // The order the audio goes through them, see effects_model.py
        effectCard("gate", R.string.fx_gate, R.string.fx_gate_text, true,
                new Param("threshold", R.string.p_threshold, -80, -10, 1, "dB"));
        eqCard(state);
        effectCard("normalize", R.string.fx_normalize, R.string.fx_normalize_text, state.loudness,
                new Param("target", R.string.p_target, -36, -6, 1, "LUFS"),
                new Param("max_boost", R.string.p_max_boost, 0, 20, 1, "dB"),
                new Param("max_cut", R.string.p_max_cut, 0, 40, 1, "dB"));
        effectCard("compressor", R.string.fx_compressor, R.string.fx_compressor_text, true,
                new Param("threshold", R.string.p_threshold, -60, 0, 1, "dB"),
                new Param("ratio", R.string.p_ratio, 1, 20, 0.5, ": 1"),
                new Param("makeup", R.string.p_makeup, 0, 24, 0.5, "dB"));
        effectCard("deesser", R.string.fx_deesser, R.string.fx_deesser_text, true,
                new Param("freq", R.string.p_freq, 2000, 12000, 100, "Hz"),
                new Param("threshold", R.string.p_threshold, -60, 0, 1, "dB"),
                new Param("max_cut", R.string.p_max_cut, 0, 24, 1, "dB"));
        effectCard("limiter", R.string.fx_limiter, R.string.fx_limiter_text, true,
                new Param("ceiling", R.string.p_ceiling, -24, 0, 0.5, "dB"));
    }

    private void effectCard(String name, int titleText, int description, boolean available, Param... params) {
        LinearLayout card = card();
        Switch on = header(card, titleText);
        on.setEnabled(available);
        on.setOnCheckedChangeListener((view, checked) -> {
            if (syncing) {
                return;
            }
            put(effect(name), "enabled", checked);
            sendEffects();
        });
        refreshers.add(() -> on.setChecked(available && effect(name).optBoolean("enabled")));

        TextView text = Ui.text(this, 13, Ui.DIM, false);
        text.setText(available ? description : R.string.fx_no_loudness);
        card.addView(text, margins(matchWrap(), 0, 2, 0, 4));

        for (Param param : params) {
            Slider slider = new Slider(this, getString(param.label), param.low, param.high, param.step, false, param::format);
            slider.setEnabled(available);
            slider.listener = value -> {
                put(effect(name), param.key, value);
                sendEffects();
            };
            refreshers.add(() -> slider.show(effect(name).optDouble(param.key, param.low)));
            card.addView(slider, matchWrap());
        }
        content.addView(card, margins(matchWrap(), 0, 0, 0, 10));
    }

    private void eqCard(MixerState state) {
        LinearLayout card = card();
        Switch on = header(card, R.string.fx_eq);
        on.setOnCheckedChangeListener((view, checked) -> {
            if (!syncing) {
                put(eq(), "enabled", checked);
                sendEq(false);
            }
        });
        refreshers.add(() -> on.setChecked(eq().optBoolean("enabled")));

        card.addView(presets(state.eqPresets, name -> {
            edited = 0;
            link.applyPreset(strip, "eq", name);
        }), margins(matchWrap(), 0, 4, 0, 4));

        Slider preamp = new Slider(this, getString(R.string.p_preamp), -24, 24, 0.5, false, value -> db(value));
        preamp.listener = value -> {
            put(eq(), "preamp", value);
            sendEq(true);
        };
        refreshers.add(() -> preamp.show(eq().optDouble("preamp", 0)));
        card.addView(preamp, matchWrap());

        JSONArray bands = bands(fx);
        for (int i = 0; i < bands.length(); i++) {
            card.addView(bandView(i), margins(matchWrap(), 0, 10, 0, 0));
        }
        content.addView(card, margins(matchWrap(), 0, 0, 0, 10));
    }

    private JSONObject band(int index) {
        JSONObject band = bands(fx).optJSONObject(index);
        return band == null ? new JSONObject() : band;
    }

    private View bandView(int index) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.outlined(this, Ui.STRIP_HIGH, Ui.LINE, 10));
        box.setPadding(dp(10), dp(6), dp(10), dp(6));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        CheckBox enabled = new CheckBox(this);
        enabled.setText(getString(R.string.eq_band, index + 1));
        enabled.setTextColor(Ui.TEXT);
        enabled.setOnCheckedChangeListener((view, checked) -> {
            if (!syncing) {
                put(band(index), "enabled", checked);
                sendEq(true);
            }
        });
        row.addView(enabled, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView kind = Ui.text(this, 14, Ui.VI, true);
        kind.setPadding(dp(12), dp(8), dp(12), dp(8));
        kind.setBackground(Ui.outlined(this, Ui.STRIP, Ui.LINE, 9));
        kind.setOnClickListener(view -> chooseType(index));
        row.addView(kind);
        box.addView(row, matchWrap());

        Slider freq = new Slider(this, getString(R.string.p_freq), 20, 20000, 0, true, EffectsActivity::hz);
        freq.listener = value -> {
            put(band(index), "freq", value);
            sendEq(true);
        };
        box.addView(freq, matchWrap());
        Slider gain = new Slider(this, getString(R.string.p_gain), -24, 24, 0.5, false, value -> db(value));
        gain.listener = value -> {
            put(band(index), "gain", value);
            sendEq(true);
        };
        box.addView(gain, matchWrap());
        Slider q = new Slider(this, getString(R.string.p_q), 0.1, 10, 0, true,
                value -> String.format(Locale.US, "%.2f", value));
        q.listener = value -> {
            put(band(index), "q", value);
            sendEq(true);
        };
        box.addView(q, matchWrap());

        refreshers.add(() -> {
            JSONObject band = band(index);
            String type = band.optString("type", "peak");
            enabled.setChecked(band.optBoolean("enabled", true));
            kind.setText(typeLabel(type) + "  ▾");
            freq.show(band.optDouble("freq", 1000));
            gain.show(band.optDouble("gain", 0));
            q.show(band.optDouble("q", 1));
            // These filters have no gain, as on the mixer's curve
            gain.setVisibility(type.equals("lowpass") || type.equals("highpass") || type.equals("notch") ? View.GONE : View.VISIBLE);
            box.setAlpha(band.optBoolean("enabled", true) ? 1f : 0.55f);
        });
        return box;
    }

    private String typeLabel(String type) {
        for (int i = 0; i < FILTER_TYPES.length; i++) {
            if (FILTER_TYPES[i].equals(type)) {
                return getString(FILTER_LABELS[i]);
            }
        }
        return type;
    }

    private void chooseType(int index) {
        String[] labels = new String[FILTER_TYPES.length];
        int checked = 0;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = getString(FILTER_LABELS[i]);
            if (FILTER_TYPES[i].equals(band(index).optString("type"))) {
                checked = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.eq_band, index + 1))
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    put(band(index), "type", FILTER_TYPES[which]);
                    sendEq(true);
                    refresh();
                    dialog.dismiss();
                })
                .show();
    }

    private interface Chosen {
        void onChosen(String name);
    }

    private View presets(List<String> names, Chosen chosen) {
        Ui.FlowLayout flow = new Ui.FlowLayout(this, 6);
        for (String name : names) {
            TextView chip = Ui.text(this, 13, Ui.TEXT, true);
            chip.setText(name);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            chip.setBackground(Ui.outlined(this, Ui.STRIP_HIGH, Ui.LINE, 9));
            chip.setOnClickListener(view -> chosen.onChosen(name));
            flow.addView(chip);
        }
        return flow;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.outlined(this, Ui.STRIP, Ui.LINE, 14));
        card.setPadding(dp(12), dp(8), dp(12), dp(10));
        return card;
    }

    private Switch header(LinearLayout card, int text) {
        Switch on = new Switch(this);
        on.setText(text);
        on.setTextColor(Ui.TEXT);
        on.setTextSize(16);
        on.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        card.addView(on, matchWrap());
        return on;
    }

    //
    // Values
    //
    private static final class Param {
        final String key;
        final int label;
        final double low;
        final double high;
        final double step;
        final String unit;

        Param(String key, int label, double low, double high, double step, String unit) {
            this.key = key;
            this.label = label;
            this.low = low;
            this.high = high;
            this.step = step;
            this.unit = unit;
        }

        String format(double value) {
            if (unit.equals("Hz")) {
                return hz(value);
            }
            String number = step < 1 ? String.format(Locale.US, "%.1f", value) : String.format(Locale.US, "%.0f", value);
            return number + " " + unit;
        }
    }

    private static String db(double value) {
        return String.format(Locale.US, "%+.1f dB", value);
    }

    private static String hz(double value) {
        return value < 1000 ? String.format(Locale.US, "%.0f Hz", value) : String.format(Locale.US, "%.1f kHz", value / 1000);
    }

    private interface Format {
        String format(double value);
    }

    private interface Moved {
        void onMoved(double value);
    }

    /** A label, the value, and a bar. "log" spreads it as the ear does frequencies. */
    private static final class Slider extends LinearLayout {
        private static final int LOG_STEPS = 1000;
        private final double low;
        private final double high;
        private final double step;
        private final boolean log;
        private final Format format;
        private final TextView value;
        private final SeekBar bar;
        private boolean showing;
        Moved listener;

        Slider(Context context, String label, double low, double high, double step, boolean log, Format format) {
            super(context);
            this.low = low;
            this.high = high;
            this.step = step;
            this.log = log;
            this.format = format;
            setOrientation(VERTICAL);
            setPadding(0, Ui.dp(context, 4), 0, 0);

            LinearLayout top = new LinearLayout(context);
            TextView name = Ui.text(context, 13, Ui.DIM, false);
            name.setText(label);
            top.addView(name, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
            value = Ui.text(context, 13, Ui.TEXT, false);
            value.setTypeface(android.graphics.Typeface.MONOSPACE);
            top.addView(value);
            addView(top, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            bar = new SeekBar(context);
            bar.setMax(log ? LOG_STEPS : (int) Math.round((high - low) / step));
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    double current = valueAt(progress);
                    value.setText(format.format(current));
                    if (fromUser && !showing && listener != null) {
                        listener.onMoved(current);
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
            });
            addView(bar, new LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(context, 36)));
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            bar.setEnabled(enabled);
            setAlpha(enabled ? 1f : 0.5f);
        }

        private double valueAt(int progress) {
            if (!log) {
                return round(low + progress * step);
            }
            double raw = low * Math.pow(high / low, progress / (double) LOG_STEPS);
            // As many digits as can be told apart
            double places = raw < 1 ? 100 : raw < 10 ? 10 : raw < 1000 ? 1 : 0.1;
            return Math.round(raw * places) / places;
        }

        private int progressOf(double current) {
            double clamped = Math.min(Math.max(current, low), high);
            if (log) {
                return (int) Math.round(Math.log(clamped / low) / Math.log(high / low) * LOG_STEPS);
            }
            return (int) Math.round((clamped - low) / step);
        }

        private static double round(double value) {
            return Math.round(value * 100) / 100.0;
        }

        /** What the mixer has, unless a finger is on it. */
        void show(double current) {
            if (bar.isPressed()) {
                return;
            }
            showing = true;
            bar.setProgress(progressOf(current));
            value.setText(format.format(current));
            showing = false;
        }
    }

    //
    // Layout shorthands
    //
    private int dp(float value) {
        return Ui.dp(this, value);
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams margins(LinearLayout.LayoutParams params, float left, float top, float right, float bottom) {
        params.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return params;
    }
}

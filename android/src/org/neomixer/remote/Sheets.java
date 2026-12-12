package org.neomixer.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The dialogs for what the mixer's window does besides faders, mute buttons and routes: the
 * menu of a strip, the settings of a route, where a program plays, and making a strip.
 */
final class Sheets {
    private Sheets() {
    }

    //
    // A strip
    //
    static void strip(Activity activity, Link link, MixerState.Strip strip) {
        LinearLayout content = column(activity);
        AlertDialog[] shown = new AlertDialog[1];

        CheckBox primary = new CheckBox(activity);
        primary.setText(strip.primary ? R.string.is_default : R.string.make_default);
        primary.setChecked(strip.primary);
        // There is always one default: another strip becomes it, this one does not stop being it
        primary.setEnabled(!strip.primary);
        primary.setOnCheckedChangeListener((view, checked) -> {
            link.setPrimary(strip);
            shown[0].dismiss();
        });
        CheckBox hold = new CheckBox(activity);
        hold.setText(R.string.hold_default);
        hold.setChecked(strip.hold);
        hold.setOnCheckedChangeListener((view, checked) -> link.setHold(strip, checked));
        if (strip.canDefault) {
            content.addView(primary);
            content.addView(hold);
            content.addView(note(activity, R.string.hold_default_hint), margins(activity, 32, 0, 0, 8));
        }

        content.addView(action(activity, R.string.effects, Ui.TEXT, () -> {
            shown[0].dismiss();
            EffectsActivity.open(activity, strip);
        }));
        if (!strip.phone) {
            content.addView(action(activity, R.string.edit, Ui.TEXT, () -> {
                shown[0].dismiss();
                MixerState state = link.state;
                if (state != null) {
                    device(activity, link, strip.type, strip, state);
                }
            }));
            content.addView(action(activity, R.string.remove, Ui.MUTE, () -> {
                shown[0].dismiss();
                new AlertDialog.Builder(activity)
                        .setMessage(activity.getString(R.string.remove_ask, strip.name))
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.remove, (dialog, which) -> link.removeDevice(strip, answer -> report(activity, answer)))
                        .show();
            }));
        }

        shown[0] = new AlertDialog.Builder(activity)
                .setTitle(strip.tag.isEmpty() ? strip.name : strip.tag + "  " + strip.name)
                .setView(scrolled(activity, content))
                .setNegativeButton(R.string.ok, null)
                .show();
    }

    //
    // A route
    //
    static void route(Activity activity, Link link, MixerState.Strip input, MixerState.Strip output) {
        LinearLayout content = column(activity);
        MixerState.RouteSetting setting = input.routeSettings.get(output.key());
        if (setting == null) {
            setting = new MixerState.RouteSetting();
        }

        CheckBox on = new CheckBox(activity);
        on.setText(R.string.route_on);
        on.setChecked(input.routes.contains(output.key()));
        on.setOnCheckedChangeListener((view, checked) -> link.setRoute(input, output, checked));
        content.addView(on);

        CheckBox own = new CheckBox(activity);
        own.setText(R.string.route_own_volume);
        own.setChecked(setting.loopback);
        content.addView(own, margins(activity, 0, 8, 0, 0));
        content.addView(note(activity, R.string.route_own_volume_hint), margins(activity, 32, 0, 0, 4));

        LinearLayout volume = new LinearLayout(activity);
        volume.setGravity(Gravity.CENTER_VERTICAL);
        FaderView fader = new FaderView(activity);
        fader.setColor(Ui.colorOf(output.type));
        fader.showValue(setting.volume);
        TextView db = Ui.text(activity, 13, Ui.DIM, false);
        db.setTypeface(android.graphics.Typeface.MONOSPACE);
        db.setText(Ui.db(setting.volume));
        fader.setListener(value -> {
            db.setText(Ui.db(value));
            link.setRouteVolume(input, output, value);
        });
        volume.addView(fader, new LinearLayout.LayoutParams(0, Ui.dp(activity, 46), 1));
        volume.addView(db, new LinearLayout.LayoutParams(Ui.dp(activity, 76), LinearLayout.LayoutParams.WRAP_CONTENT));
        volume.setVisibility(setting.loopback ? View.VISIBLE : View.GONE);
        content.addView(volume, margins(activity, 0, 4, 0, 0));

        own.setOnCheckedChangeListener((view, checked) -> {
            link.setLoopback(input, output, checked);
            volume.setVisibility(checked ? View.VISIBLE : View.GONE);
        });

        new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.route_title, input.name, output.tag + " " + output.name))
                .setView(scrolled(activity, content))
                .setNegativeButton(R.string.ok, null)
                .show();
    }

    //
    // A program
    //
    static void app(Activity activity, Link link, MixerState.App app, MixerState state) {
        LinearLayout content = column(activity);
        AlertDialog[] shown = new AlertDialog[1];
        boolean playing = app.appType.equals("sink_input");

        TextView heading = Ui.text(activity, 13, Ui.DIM, false);
        heading.setText(playing ? R.string.app_plays_to : R.string.app_records_from);
        content.addView(heading);

        List<MixerState.Target> targets = state.targets.get(app.appType);
        if (!app.movable || targets == null) {
            content.addView(note(activity, R.string.app_not_movable), margins(activity, 0, 6, 0, 6));
        } else {
            RadioGroup group = new RadioGroup(activity);
            for (int i = 0; i < targets.size(); i++) {
                MixerState.Target target = targets.get(i);
                RadioButton option = new RadioButton(activity);
                option.setId(i + 1);
                option.setText(target.name.isEmpty() ? activity.getString(R.string.app_default) : target.label);
                group.addView(option);
                if (target.name.equals(app.device)) {
                    group.check(i + 1);
                }
            }
            group.setOnCheckedChangeListener((view, checkedId) -> {
                link.setAppDevice(app, targets.get(checkedId - 1).name);
                shown[0].dismiss();
            });
            content.addView(group);
        }

        if (app.state.equals("offline")) {
            content.addView(action(activity, R.string.app_forget, Ui.MUTE, () -> {
                link.forgetApp(app);
                shown[0].dismiss();
            }), margins(activity, 0, 8, 0, 0));
        }

        shown[0] = new AlertDialog.Builder(activity)
                .setTitle(app.name)
                .setView(scrolled(activity, content))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    //
    // Making or changing a strip
    //
    /** "strip" null makes a new one of "kind": hi, vi, a or b. */
    static void device(Activity activity, Link link, String kind, MixerState.Strip strip, MixerState state) {
        boolean virtual = kind.equals("vi") || kind.equals("b");
        LinearLayout content = column(activity);

        EditText nick = field(activity, content, R.string.field_nick, strip == null ? "" : strip.name, false);
        EditText name = virtual ? field(activity, content, R.string.field_name, strip == null ? "" : strip.deviceName, true) : null;

        String[] channelMap = {"Stereo"};
        CheckBox external = null;
        if (virtual) {
            if (strip != null) {
                channelMap[0] = null;
            }
            label(activity, content, R.string.field_channel_map);
            TextView map = Ui.text(activity, 15, Ui.VI, true);
            map.setPadding(Ui.dp(activity, 12), Ui.dp(activity, 9), Ui.dp(activity, 12), Ui.dp(activity, 9));
            map.setBackground(Ui.outlined(activity, Ui.STRIP_HIGH, Ui.LINE, 9));
            map.setText((channelMap[0] == null ? String.join(" ", strip.channels) : channelMap[0]) + "  ▾");
            map.setOnClickListener(view -> {
                String[] maps = state.channelMaps.toArray(new String[0]);
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.field_channel_map)
                        .setSingleChoiceItems(maps, state.channelMaps.indexOf(channelMap[0]), (dialog, which) -> {
                            channelMap[0] = maps[which];
                            map.setText(maps[which] + "  ▾");
                            dialog.dismiss();
                        })
                        .show();
            });
            content.addView(map, margins(activity, 0, 4, 0, 0));

            external = new CheckBox(activity);
            external.setText(R.string.field_external);
            external.setChecked(strip != null && strip.external);
            content.addView(external, margins(activity, 0, 8, 0, 0));
        }

        // A new hardware strip is one of the PC's sound cards
        String[] card = {null};
        if (!virtual && strip == null) {
            label(activity, content, R.string.field_device);
            RadioGroup cards = new RadioGroup(activity);
            TextView loading = note(activity, R.string.loading_hardware);
            content.addView(loading);
            content.addView(cards);
            List<String> names = new ArrayList<>();
            link.listHardware(kind, answer -> {
                JSONArray devices = answer.optJSONArray("devices");
                if (devices == null || devices.length() == 0) {
                    loading.setText(R.string.no_hardware);
                } else {
                    loading.setVisibility(View.GONE);
                }
                for (int i = 0; devices != null && i < devices.length(); i++) {
                    JSONObject device = devices.optJSONObject(i);
                    RadioButton option = new RadioButton(activity);
                    option.setId(i + 1);
                    option.setText(device.optString("description", device.optString("name")));
                    names.add(device.optString("name"));
                    cards.addView(option);
                }
            });
            cards.setOnCheckedChangeListener((view, checkedId) -> {
                card[0] = names.get(checkedId - 1);
                RadioButton chosen = view.findViewById(checkedId);
                if (nick.getText().toString().trim().isEmpty() && chosen != null) {
                    nick.setText(chosen.getText());
                }
            });
        }

        int title = strip != null ? 0 : kind.equals("hi") ? R.string.add_hi : kind.equals("vi") ? R.string.add_vi
                : kind.equals("a") ? R.string.add_a : R.string.add_b;
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(strip != null ? activity.getString(R.string.edit_strip, strip.name) : activity.getString(title))
                .setView(scrolled(activity, content))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, null)
                .show();

        CheckBox externalBox = external;
        Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        // Stays open when the mixer says no, so what was typed is not lost
        ok.setOnClickListener(view -> {
            JSONObject fields = new JSONObject();
            try {
                fields.put("nick", nick.getText().toString().trim());
                if (name != null) {
                    fields.put("name", name.getText().toString().trim());
                }
                if (channelMap[0] != null && virtual) {
                    fields.put("channel_map", channelMap[0]);
                }
                if (externalBox != null) {
                    fields.put("external", externalBox.isChecked());
                }
                if (card[0] != null) {
                    fields.put("device", card[0]);
                }
            } catch (JSONException e) {
                return;
            }
            if (!virtual && strip == null && card[0] == null) {
                Toast.makeText(activity, R.string.error_invalid, Toast.LENGTH_SHORT).show();
                return;
            }
            ok.setEnabled(false);
            Link.Reply reply = answer -> {
                ok.setEnabled(true);
                if (report(activity, answer)) {
                    dialog.dismiss();
                }
            };
            if (strip == null) {
                link.newDevice(kind, fields, reply);
            } else {
                link.editDevice(strip, fields, reply);
            }
        });
    }

    /** Says what went wrong, returns if nothing did. */
    private static boolean report(Activity activity, JSONObject answer) {
        if (answer.optBoolean("ok")) {
            return true;
        }
        String error = answer.optString("error");
        int text = error.equals("name_taken") ? R.string.error_name_taken
                : error.equals("phone") ? R.string.error_phone : R.string.error_invalid;
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
        return false;
    }

    //
    // Pieces
    //
    private static LinearLayout column(Activity activity) {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(activity, 22), Ui.dp(activity, 8), Ui.dp(activity, 22), Ui.dp(activity, 4));
        return content;
    }

    private static View scrolled(Activity activity, View content) {
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);
        return scroll;
    }

    private static TextView note(Activity activity, int text) {
        TextView note = Ui.text(activity, 12.5f, Ui.DIM, false);
        note.setText(text);
        return note;
    }

    private static void label(Activity activity, LinearLayout content, int text) {
        TextView label = Ui.text(activity, 13, Ui.DIM, false);
        label.setText(text);
        content.addView(label, margins(activity, 0, 12, 0, 0));
    }

    private static EditText field(Activity activity, LinearLayout content, int text, String value, boolean plain) {
        label(activity, content, text);
        EditText field = new EditText(activity);
        field.setSingleLine(true);
        field.setInputType(plain ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS : InputType.TYPE_CLASS_TEXT);
        field.setText(value);
        content.addView(field, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return field;
    }

    private static TextView action(Activity activity, int text, int color, Runnable run) {
        TextView action = Ui.text(activity, 15, color, true);
        action.setText(text);
        action.setPadding(Ui.dp(activity, 4), Ui.dp(activity, 12), Ui.dp(activity, 4), Ui.dp(activity, 12));
        action.setOnClickListener(view -> run.run());
        return action;
    }

    private static LinearLayout.LayoutParams margins(Activity activity, float left, float top, float right, float bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(Ui.dp(activity, left), Ui.dp(activity, top), Ui.dp(activity, right), Ui.dp(activity, bottom));
        return params;
    }
}

package org.neomixer.remote;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the mixer last said it looks like. Never changed after it was parsed. */
final class MixerState {

    static final class Strip {
        String type;
        String id;
        String name;
        int volume;
        boolean mute;
        boolean present;
        /** One of the two devices that are a phone's audio */
        boolean phone;
        /** A1, B2: outputs only */
        String tag = "";
        /** The outputs an input plays into, as type + id */
        final Set<String> routes = new HashSet<>();
        /** Per output, as type + id: whether the route has a volume of its own, and that volume */
        final Map<String, RouteSetting> routeSettings = new HashMap<>();
        /** The default device of its kind, and whether it stays that */
        boolean primary;
        boolean hold;
        /** Only virtual strips can be made the default, as in the mixer */
        boolean canDefault;
        /** Its name in the sound server, and the sound card's name for a hardware strip */
        String deviceName = "";
        String description = "";
        boolean external;
        final List<String> channels = new ArrayList<>();
        /** {"bypass", "eq", "effects"}, as the mixer's models have them. Never null. */
        JSONObject fx = new JSONObject();

        /** The EQ or one of the effects does something */
        boolean fxActive() {
            return !fx.optBoolean("bypass") && fxConfigured();
        }

        /** The EQ or one of the effects is switched on, bypassed or not */
        boolean fxConfigured() {
            JSONObject eq = fx.optJSONObject("eq");
            if (eq != null && eq.optBoolean("enabled")) {
                return true;
            }
            JSONObject effects = fx.optJSONObject("effects");
            for (java.util.Iterator<String> names = effects == null ? null : effects.keys(); names != null && names.hasNext(); ) {
                JSONObject effect = effects.optJSONObject(names.next());
                if (effect != null && effect.optBoolean("enabled")) {
                    return true;
                }
            }
            return false;
        }

        boolean isInput() {
            return type.equals("hi") || type.equals("vi");
        }

        String key() {
            return type + id;
        }
    }

    static final class RouteSetting {
        int volume = 100;
        boolean loopback;
    }

    /** Somewhere a program can play to or record from: a label, and the name the mixer goes by. "" is the default. */
    static final class Target {
        String label;
        String name;
    }

    static final class App {
        String appType;
        String key;
        String name;
        int volume;
        boolean mute;
        /** active, idle or offline */
        String state;
        /** Where it was moved to, "" for the default */
        String device = "";
        boolean movable = true;

        String key() {
            return appType + "/" + key;
        }
    }

    final List<Strip> strips = new ArrayList<>();
    final List<App> apps = new ArrayList<>();
    /** By app type: where a program can be moved to */
    final Map<String, List<Target>> targets = new HashMap<>();
    final List<String> eqPresets = new ArrayList<>();
    final List<String> fxPresets = new ArrayList<>();
    final List<String> channelMaps = new ArrayList<>();
    /** The PC can do loudness normalization */
    boolean loudness = true;
    /** Whether the mixer sends more than volumes and routes: older ones do not */
    boolean full;

    Strip strip(String type, String id) {
        for (Strip strip : strips) {
            if (strip.type.equals(type) && strip.id.equals(id)) {
                return strip;
            }
        }
        return null;
    }

    App app(String appType, String key) {
        for (App app : apps) {
            if (app.appType.equals(appType) && app.key.equals(key)) {
                return app;
            }
        }
        return null;
    }

    List<Strip> outputs() {
        List<Strip> outputs = new ArrayList<>();
        for (Strip strip : strips) {
            if (!strip.isInput()) {
                outputs.add(strip);
            }
        }
        return outputs;
    }

    static MixerState parse(JSONObject message) throws JSONException {
        MixerState state = new MixerState();
        JSONArray strips = message.getJSONArray("strips");
        for (int i = 0; i < strips.length(); i++) {
            JSONObject json = strips.getJSONObject(i);
            Strip strip = new Strip();
            strip.type = json.getString("type");
            strip.id = json.getString("id");
            strip.name = json.optString("name", "?");
            strip.volume = json.optInt("volume", 100);
            strip.mute = json.optBoolean("mute");
            strip.present = json.optBoolean("present", true);
            strip.phone = json.optBoolean("phone");
            strip.tag = json.optString("tag", "");
            JSONArray routes = json.optJSONArray("routes");
            for (int r = 0; routes != null && r < routes.length(); r++) {
                strip.routes.add(routes.getString(r));
            }
            JSONObject settings = json.optJSONObject("route_settings");
            if (settings != null) {
                for (java.util.Iterator<String> keys = settings.keys(); keys.hasNext(); ) {
                    String key = keys.next();
                    JSONObject setting = settings.getJSONObject(key);
                    RouteSetting route = new RouteSetting();
                    route.volume = setting.optInt("volume", 100);
                    route.loopback = setting.optBoolean("loopback");
                    strip.routeSettings.put(key, route);
                }
            }
            strip.primary = json.optBoolean("primary");
            strip.hold = json.optBoolean("hold");
            strip.canDefault = json.optBoolean("can_default");
            strip.deviceName = json.optString("device_name", "");
            strip.description = json.optString("description", "");
            strip.external = json.optBoolean("external");
            strings(json.optJSONArray("channels"), strip.channels);
            JSONObject fx = json.optJSONObject("fx");
            if (fx != null) {
                strip.fx = fx;
            }
            state.strips.add(strip);
        }

        JSONArray apps = message.optJSONArray("apps");
        for (int i = 0; apps != null && i < apps.length(); i++) {
            JSONObject json = apps.getJSONObject(i);
            App app = new App();
            app.appType = json.getString("app_type");
            app.key = json.getString("key");
            app.name = json.optString("name", app.key);
            app.volume = json.optInt("volume", 100);
            app.mute = json.optBoolean("mute");
            app.state = json.optString("state", "offline");
            app.device = json.optString("device", "");
            app.movable = json.optBoolean("movable", true);
            state.apps.add(app);
        }

        state.full = message.has("targets");
        JSONObject targets = message.optJSONObject("targets");
        for (java.util.Iterator<String> types = targets == null ? null : targets.keys(); types != null && types.hasNext(); ) {
            String appType = types.next();
            JSONArray list = targets.getJSONArray(appType);
            List<Target> entries = new ArrayList<>();
            for (int i = 0; i < list.length(); i++) {
                JSONArray pair = list.getJSONArray(i);
                Target target = new Target();
                target.label = pair.getString(0);
                target.name = pair.getString(1);
                entries.add(target);
            }
            state.targets.put(appType, entries);
        }
        strings(message.optJSONArray("eq_presets"), state.eqPresets);
        strings(message.optJSONArray("fx_presets"), state.fxPresets);
        strings(message.optJSONArray("channel_maps"), state.channelMaps);
        state.loudness = message.optBoolean("loudness", true);
        return state;
    }

    private static void strings(JSONArray array, List<String> into) throws JSONException {
        for (int i = 0; array != null && i < array.length(); i++) {
            into.add(array.getString(i));
        }
    }
}

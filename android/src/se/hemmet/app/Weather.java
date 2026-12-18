package se.hemmet.app;

import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * Weather for the "Fråga" button, from Open-Meteo (free, no key). Only the place (a town name, or the
 * phone's position rounded to about a kilometre) leaves the phone, never what was said.
 */
final class Weather {

    static String get(Context c, String place) {
        try {
            double lat, lon;
            String label;
            if (place != null && !place.trim().isEmpty()) {
                JSONObject g = new JSONObject(http("https://geocoding-api.open-meteo.com/v1/search?count=1&language=sv&format=json&name="
                    + URLEncoder.encode(place.trim(), "UTF-8")));
                JSONArray res = g.optJSONArray("results");
                if (res == null || res.length() == 0) return error("Hittade ingen ort som heter " + place.trim() + ".");
                JSONObject r = res.getJSONObject(0);
                lat = r.getDouble("latitude");
                lon = r.getDouble("longitude");
                label = r.optString("name", place.trim());
            } else {
                Location l = lastLocation(c);
                if (l == null) return error(hasLocationPermission(c)
                    ? "Telefonen vet inte var den är just nu. Säg orten i frågan."
                    : "Hemmet vet inte var du är. Säg orten i frågan, eller tillåt plats för Hemmet.");
                lat = l.getLatitude();
                lon = l.getLongitude();
                label = "där du är";
            }
            JSONObject f = new JSONObject(http(String.format(java.util.Locale.ROOT,
                "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&timezone=auto&forecast_days=3&wind_speed_unit=ms"
                + "&current=temperature_2m,apparent_temperature,precipitation,weather_code,wind_speed_10m"
                + "&hourly=temperature_2m,precipitation_probability,weather_code"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,precipitation_probability_max,sunrise,sunset",
                lat, lon)));
            JSONObject out = new JSONObject();
            out.put("plats", label);
            JSONObject cur = f.optJSONObject("current");
            if (cur != null) {
                JSONObject now = new JSONObject();
                now.put("tid", cur.optString("time"));
                now.put("temp", cur.optDouble("temperature_2m"));
                now.put("kanns_som", cur.optDouble("apparent_temperature"));
                now.put("nederbord_mm", cur.optDouble("precipitation"));
                now.put("vind_ms", cur.optDouble("wind_speed_10m"));
                now.put("vader", text(cur.optInt("weather_code", -1)));
                out.put("nu", now);
            }
            JSONObject h = f.optJSONObject("hourly");
            if (h != null) {
                JSONArray t = h.optJSONArray("time"), temp = h.optJSONArray("temperature_2m"), pp = h.optJSONArray("precipitation_probability"), wc = h.optJSONArray("weather_code");
                String nowTime = cur == null ? "" : cur.optString("time");
                JSONArray hours = new JSONArray();
                for (int k = 0; t != null && k < t.length() && hours.length() < 12; k++) {
                    String tt = t.optString(k);
                    if (tt.compareTo(nowTime) < 0 || k % 2 != 0) continue;
                    JSONObject o = new JSONObject();
                    o.put("tid", tt);
                    o.put("temp", temp == null ? null : temp.optDouble(k));
                    o.put("regn_procent", pp == null ? null : pp.optInt(k));
                    o.put("vader", wc == null ? "" : text(wc.optInt(k, -1)));
                    hours.put(o);
                }
                out.put("timmar", hours);
            }
            JSONObject d = f.optJSONObject("daily");
            if (d != null) {
                JSONArray t = d.optJSONArray("time");
                JSONArray days = new JSONArray();
                for (int k = 0; t != null && k < t.length(); k++) {
                    JSONObject o = new JSONObject();
                    o.put("datum", t.optString(k));
                    o.put("max", d.optJSONArray("temperature_2m_max").optDouble(k));
                    o.put("min", d.optJSONArray("temperature_2m_min").optDouble(k));
                    o.put("nederbord_mm", d.optJSONArray("precipitation_sum").optDouble(k));
                    o.put("regn_procent", d.optJSONArray("precipitation_probability_max").optInt(k));
                    o.put("vader", text(d.optJSONArray("weather_code").optInt(k, -1)));
                    o.put("sol_upp", d.optJSONArray("sunrise").optString(k));
                    o.put("sol_ner", d.optJSONArray("sunset").optString(k));
                    days.put(o);
                }
                out.put("dagar", days);
            }
            return out.toString();
        } catch (Exception e) {
            return error("Vädret gick inte att hämta just nu.");
        }
    }

    static boolean hasLocationPermission(Context c) {
        return Build.VERSION.SDK_INT < 23
            || c.checkSelfPermission("android.permission.ACCESS_COARSE_LOCATION") == PackageManager.PERMISSION_GRANTED
            || c.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") == PackageManager.PERMISSION_GRANTED;
    }

    static Location lastLocation(Context c) {
        if (!hasLocationPermission(c)) return null;
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return null;
        Location best = null;
        for (String p : new String[]{"network", "fused", "passive", "gps"}) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (Exception ignored) { }
        }
        return best;
    }

    static String text(int code) {
        if (code == 0) return "klart";
        if (code == 1) return "mest klart";
        if (code == 2) return "halvklart";
        if (code == 3) return "mulet";
        if (code == 45 || code == 48) return "dimma";
        if (code >= 51 && code <= 57) return "duggregn";
        if (code == 66 || code == 67) return "underkylt regn";
        if (code >= 61 && code <= 65) return "regn";
        if (code >= 71 && code <= 77) return "snö";
        if (code >= 80 && code <= 82) return "regnskurar";
        if (code == 85 || code == 86) return "snöbyar";
        if (code >= 95) return "åska";
        return "okänt";
    }

    static String error(String msg) {
        try { return new JSONObject().put("error", msg).toString(); } catch (Exception e) { return "{\"error\":\"fel\"}"; }
    }

    static String http(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(7000);
        con.setReadTimeout(7000);
        con.setRequestProperty("Accept", "application/json");
        try {
            if (con.getResponseCode() != 200) throw new IllegalStateException("http " + con.getResponseCode());
            BufferedReader r = new BufferedReader(new InputStreamReader(con.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            return sb.toString();
        } finally {
            con.disconnect();
        }
    }

    private Weather() { }
}

package vn.edu.course.helloworld;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Filters the authorized API snapshot only; keeps original objects and their IDs. */
final class UniSpaceSearch {
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");

    private UniSpaceSearch() {}

    static String normalize(String value) {
        if (value == null) return "";
        String plain = Normalizer.normalize(value, Normalizer.Form.NFD)
                .toLowerCase(Locale.ROOT).replace('đ', 'd');
        return SPACES.matcher(MARKS.matcher(plain).replaceAll("")).replaceAll(" ").trim();
    }

    static JSONArray spaces(JSONArray source, String query) {
        return described(source, query, false);
    }

    static JSONArray channels(JSONArray source, String query) {
        return described(source, query, true);
    }

    private static JSONArray described(JSONArray source, String query, boolean channel) {
        String normalized = normalize(query);
        // Accept Discord's familiar "# channel" notation, as well as the bare channel name.
        if (channel && normalized.startsWith("#")) normalized = normalized.substring(1).trim();
        String[] words = words(normalized);
        JSONArray result = new JSONArray();
        if (source == null) return result;
        for (int i = 0; i < source.length(); i++) {
            JSONObject item = source.optJSONObject(i);
            if (item != null && matches(item.optString("name") + " " + item.optString("description"), words)) {
                result.put(item);
            }
        }
        return result;
    }

    static JSONArray members(JSONArray source, String query, long roleId) {
        String[] words = words(normalize(query));
        JSONArray result = new JSONArray();
        if (source == null) return result;
        for (int i = 0; i < source.length(); i++) {
            JSONObject member = source.optJSONObject(i);
            if (member == null) continue;
            JSONObject role = member.optJSONObject("role");
            if (roleId != 0 && (role == null || role.optLong("id") != roleId)) continue;
            if (matches(member.optString("displayName") + " @" + member.optString("username"), words)) {
                result.put(member);
            }
        }
        return result;
    }

    private static String[] words(String query) {
        return query.isEmpty() ? new String[0] : query.split(" ");
    }

    private static boolean matches(String value, String[] words) {
        String searchable = normalize(value);
        for (String word : words) if (!searchable.contains(word)) return false;
        return true;
    }
}

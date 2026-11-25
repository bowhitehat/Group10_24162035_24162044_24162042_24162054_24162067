package vn.edu.course.helloworld;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.*;

public class UniSpaceSearchTest {
    private JSONObject described(long id, String name, String description) throws Exception {
        return new JSONObject().put("id", id).put("name", name).put("description", description);
    }

    private JSONObject member(long id, String name, String username, long roleId) throws Exception {
        return new JSONObject().put("userId", id).put("displayName", name).put("username", username)
                .put("role", roleId == 0 ? JSONObject.NULL : new JSONObject().put("id", roleId).put("name", "Role"));
    }

    @Test public void normalizesVietnameseCombiningMarksUnicodeSpacesAndLocale() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertEquals("do an thiet ke", UniSpaceSearch.normalize("  ĐỒ\u00a0ÁN\tThiết  Kế\n"));
            assertEquals("idea", UniSpaceSearch.normalize("IDEA"));
            assertEquals("", UniSpaceSearch.normalize(null));
        } finally { Locale.setDefault(previous); }
    }

    @Test public void findsSpaceByNameAndDescriptionAllWordsInAnyOrder() throws Exception {
        JSONObject target = described(7, "Dự án Thiết kế", "Đồ án nhóm");
        JSONArray source = new JSONArray().put(target).put(described(9, "Lập trình", "Máy tính"));
        assertSame(target, UniSpaceSearch.spaces(source, "  DO AN  ").getJSONObject(0));
        assertEquals(1, UniSpaceSearch.spaces(source, "nhom thiet").length());
        assertEquals(0, UniSpaceSearch.spaces(source, "thiet may").length());
        assertEquals(0, UniSpaceSearch.spaces(source, "không tồn tại").length());
    }

    @Test public void clearingQueryRestoresOriginalOrderAndObjectsWithoutMutation() throws Exception {
        JSONArray source = new JSONArray().put(described(31, "B", "")).put(described(8, "A", ""));
        String before = source.toString();
        JSONArray result = UniSpaceSearch.spaces(source, "  \t");
        assertEquals(2, result.length());
        assertSame(source.getJSONObject(0), result.getJSONObject(0));
        assertEquals(8, result.getJSONObject(1).getLong("id"));
        assertEquals(before, source.toString());
    }

    @Test public void channelSearchAcceptsHashAndKeepsConversationLink() throws Exception {
        JSONObject target = described(6, "Thiết kế", "Đồ án").put("conversationId", 998);
        JSONArray source = new JSONArray().put(target).put(described(8, "chung", "Trò chuyện"));
        JSONArray result = UniSpaceSearch.channels(source, " # THIET KE ");
        assertEquals(1, result.length());
        assertSame(target, result.getJSONObject(0));
        assertEquals(998, result.getJSONObject(0).getLong("conversationId"));
        assertEquals(1, UniSpaceSearch.channels(source, "do an").length());
        assertEquals(2, UniSpaceSearch.channels(source, "#").length());
    }

    @Test public void memberSearchMatchesDisplayNameAndUsernameWithOptionalAtSign() throws Exception {
        JSONArray source = new JSONArray().put(member(2, "Bảo Trân", "bao.tran", 11))
                .put(member(3, "Hà Linh", "ha.linh", 12));
        assertEquals(2, UniSpaceSearch.members(source, "", 0).length());
        assertEquals(2, UniSpaceSearch.members(source, "", 11).getJSONObject(0).getLong("userId"));
        assertEquals(1, UniSpaceSearch.members(source, "TRAN BAO", 0).length());
        assertEquals(1, UniSpaceSearch.members(source, "@bao.tran", 0).length());
        assertEquals(1, UniSpaceSearch.members(source, "HA.LINH", 0).length());
    }

    @Test public void memberQueryAndRoleCombineByIdEvenIfRoleNamesMatch() throws Exception {
        JSONArray source = new JSONArray().put(member(2, "Bảo Trân", "bao.tran", 11))
                .put(member(3, "Hà Linh", "ha.linh", 12))
                .put(member(4, "Minh Nguyễn", "minh.nguyen", 0));
        assertEquals(0, UniSpaceSearch.members(source, "bao", 12).length());
        assertEquals(1, UniSpaceSearch.members(source, "bao", 11).length());
        assertEquals(1, UniSpaceSearch.members(source, "", 12).length());
        assertEquals(0, UniSpaceSearch.members(source, "", 99).length());
        assertEquals(3, UniSpaceSearch.members(source, "", 0).length());
        assertEquals(3, source.length());
    }

    @Test public void nullOrIncompleteSnapshotsAreSafeAndQueryIsLiteral() throws Exception {
        assertEquals(0, UniSpaceSearch.spaces(null, "").length());
        assertEquals(0, UniSpaceSearch.members(null, "", 0).length());
        JSONArray source = new JSONArray().put(JSONObject.NULL).put("bad").put(new JSONObject());
        assertEquals(1, UniSpaceSearch.spaces(source, "").length());
        assertEquals(0, UniSpaceSearch.channels(source, ".*").length());
        assertEquals(0, UniSpaceSearch.members(source, "[", 0).length());
    }
}

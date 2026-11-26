package vn.edu.course.helloworld;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class RoleAppearanceTest {
    @Test public void validatesFullHexColorsOnly() {
        assertTrue(RoleAppearance.valid("#aBc123"));
        for (String invalid : new String[]{"#FFF", "red", "", "#GGGGGG", "FFFFFF", "#00000000"})
            assertFalse(RoleAppearance.valid(invalid));
        assertFalse(RoleAppearance.valid(null));
    }
    @Test public void usesDefaultsForLegacyAndInvalidDataAndNormalizesSavedColors() throws Exception {
        assertEquals("#D97706", RoleAppearance.background(new JSONObject().put("name", "Owner")));
        assertEquals("#7C3AED", RoleAppearance.background(new JSONObject().put("name", "Admin")));
        assertEquals("#64748B", RoleAppearance.background(null));
        assertEquals("#5865F2", RoleAppearance.background(new JSONObject().put("name", "Design").put("colorHex", "broken")));
        assertEquals("#ABCDEF", RoleAppearance.background(new JSONObject().put("colorHex", "#abcdef")));
    }
    @Test public void choosesReadableTextForWhiteBlackAndMidtoneBackgrounds() {
        assertEquals("#000000", RoleAppearance.foreground("#FFFFFF"));
        assertEquals("#FFFFFF", RoleAppearance.foreground("#000000"));
        assertEquals("#000000", RoleAppearance.foreground("#777777"));
        assertEquals("#FFFFFF", RoleAppearance.foreground("#5865F2"));
        assertEquals("#FFFFFF", RoleAppearance.foreground(null));
    }
}

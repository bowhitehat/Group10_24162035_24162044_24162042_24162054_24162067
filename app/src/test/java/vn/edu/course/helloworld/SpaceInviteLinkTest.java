package vn.edu.course.helloworld;

import org.junit.Test;
import static org.junit.Assert.*;

public class SpaceInviteLinkTest {
    private final String token = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ";

    @Test public void parsesTokensAndSupportedLinks() {
        assertEquals(43, token.length());
        assertEquals(token, SpaceInviteLink.tokenFrom(token));
        assertEquals(token, SpaceInviteLink.tokenFrom("zolo://invite/" + token));
        assertEquals(token, SpaceInviteLink.tokenFrom("https://zolo.app/invite/" + token));
        assertEquals(token, SpaceInviteLink.tokenFrom("  zolo://invite/" + token + "  "));
    }

    @Test public void rejectsUntrustedOrAmbiguousLinks() {
        String[] invalid = {null, "", "short", "http://zolo.app/invite/" + token,
                "https://evil.test/invite/" + token, "zolo://evil/" + token,
                "zolo://user@invite/" + token, "zolo://invite:80/" + token,
                "zolo://invite/" + token + "?admin=true", "zolo://invite/" + token + "#x",
                "zolo://invite/%61" + token.substring(1), "zolo://invite/" + token + "/extra",
                "https://zolo.app/p/" + token, "javascript:" + token};
        for (String value : invalid) assertNull(value, SpaceInviteLink.tokenFrom(value));
    }
}

package learning.project.userloginservice.service;

import static org.junit.jupiter.api.Assertions.*;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import learning.project.userloginservice.dto.GithubUserInfo;
import learning.project.userloginservice.model.OAuthProvider;
import learning.project.userloginservice.service.GithubTokenCipher.CredentialUnavailable;
import tools.jackson.databind.json.JsonMapper;

class GithubTokenCipherTest {
    static String key() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Test
    void requiresDedicatedValidConfiguration() {
        for (String invalid : new String[]{"", "invalid!", "YQ=="}) {
            assertThrows(IllegalStateException.class, () -> new GithubTokenCipher(invalid, ""));
            if (!invalid.isEmpty()) assertThrows(IllegalStateException.class, () -> new GithubTokenCipher(key(), invalid));
        }
    }

    @Test
    void authenticatedEncryptionBindsAccountAndIdentityAndRejectsPlaintext() {
        var cipher = new GithubTokenCipher(key(), "");
        var stored = cipher.encrypt("user", "42", "fixture");
        assertFalse(stored.contains("fixture"));
        assertNotEquals(stored, cipher.encrypt("user", "42", "fixture"));
        assertEquals("fixture", cipher.decrypt("user", "42", stored));
        assertThrows(CredentialUnavailable.class, () -> cipher.decrypt("other", "42", stored));
        assertThrows(CredentialUnavailable.class, () -> cipher.decrypt("user", "43", stored));
        assertThrows(CredentialUnavailable.class, () -> new GithubTokenCipher(key(), "").decrypt("user", "42", stored));
        int offset = stored.lastIndexOf('.') + 1;
        String altered = stored.substring(0, offset) + (stored.charAt(offset) == 'A' ? 'B' : 'A') + stored.substring(offset + 1);
        for (String bad : new String[]{null, "", "fixture", "v1.bad.data", altered}) {
            assertThrows(CredentialUnavailable.class, () -> cipher.decrypt("user", "42", bad));
        }
    }

    @Test
    void credentialsStayOutOfDtoStringsAndJson() {
        var profile = new GithubUserInfo(Map.of("id", 42, "login", "alice"), "github", "sensitive-fixture");
        var mapper = JsonMapper.builder().build();
        assertFalse(profile.toString().contains("sensitive-fixture"));
        assertFalse(mapper.writeValueAsString(profile).contains("sensitive-fixture"));
        var provider = new OAuthProvider();
        provider.setEncryptedAccessToken("sealed-fixture");
        assertFalse(mapper.writeValueAsString(provider).contains("sealed-fixture"));
    }
}

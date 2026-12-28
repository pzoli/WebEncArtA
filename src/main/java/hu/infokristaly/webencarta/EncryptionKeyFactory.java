package hu.infokristaly.webencarta;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.util.Base64;

final class EncryptionKeyFactory {

    private EncryptionKeyFactory() {
    }

    static SecretKey fromPassword(String base64Key, String password) {
        if (password.length() > base64Key.length()) {
            throw new IllegalArgumentException("A jelszó túl hosszú");
        }
        String keyBase64 = password + base64Key.substring(password.length());
        return new SecretKeySpec(Base64.getDecoder().decode(keyBase64), "AES");
    }
}

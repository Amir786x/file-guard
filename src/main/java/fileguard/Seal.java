package fileguard;

import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * Makes seals for snapshots. A plain fingerprint shows damage, but anyone can make a new one.
 * A seal (an HMAC) also needs the password, so a tampered snapshot cannot be made to look right.
 */
final class Seal {
    private static final int ROUNDS = 600_000; // slow on purpose, so the password is hard to guess

    private Seal() {
    }

    static String newSalt() {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return HexFormat.of().formatHex(salt);
    }

    static String make(byte[] data, String salt, char[] password) throws IOException {
        try {
            var spec = new PBEKeySpec(password, HexFormat.of().parseHex(salt), ROUNDS, 256);
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            spec.clearPassword();
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IOException("The seal could not be checked.", e);
        }
    }
}

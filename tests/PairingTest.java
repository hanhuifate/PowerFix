package com.operit.powerfix;

import java.security.Signature;
import java.util.Arrays;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** Host checks use generated test keys only. Android Keystore and notifications require a phone. */
public final class PairingTest {
    private static int checks;

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("failed check " + (checks + 1));
        checks++;
    }

    public static void main(String[] args) throws Exception {
        check("001234".equals(PairingService.parseCode(" 001234 ")));
        check("000000".equals(PairingService.parseCode("000000")));
        for (String invalid : new String[]{null, "", "12345", "1234567", "12 3456", "00000a", "001234:12345"}) {
            check(PairingService.parseCode(invalid) == null);
        }
        AdbIdentity first = AdbIdentity.create();
        KeyGenerator aes = KeyGenerator.getInstance("AES");
        aes.init(256);
        SecretKey device = aes.generateKey();
        byte[] encoded = first.encode(device);
        check(!Arrays.equals(encoded, first.encode(device)));
        AdbIdentity next = AdbIdentity.decode(encoded, device);
        check(Arrays.equals(first.certificate.getEncoded(), next.certificate.getEncoded()));
        check(first.certificate.getNotAfter().getTime() > System.currentTimeMillis() + 365L * 86400000);
        byte[] message = new byte[]{1, 2, 3};
        Signature sign = Signature.getInstance("SHA256withRSA");
        sign.initSign(next.key);
        sign.update(message);
        byte[] signature = sign.sign();
        sign.initVerify(first.certificate);
        sign.update(message);
        check(sign.verify(signature));
        try {
            AdbIdentity.decode(encoded, aes.generateKey());
            throw new AssertionError("accepted identity from another device");
        } catch (javax.crypto.AEADBadTagException expected) {
            checks++;
        }
        System.out.println(checks + " pairing checks passed");
    }
}

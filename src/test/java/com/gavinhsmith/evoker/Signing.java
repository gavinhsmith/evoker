package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;

/** Test keys in place of evoker's, and evoker.jar signatures made with them, as the workflows and sign-release.sh make. */
final class Signing {
    static final KeyPair RELEASE = generate(), BETA = generate();

    private Signing() {}

    private static KeyPair generate() {
        try {
            KeyPairGenerator ec = KeyPairGenerator.getInstance("EC");
            ec.initialize(new ECGenParameterSpec("secp256r1"));
            return ec.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Self-update trusts the test keys, until untrust. */
    static void trust() {
        SelfUpdate.releaseKeys = listOf(RELEASE.getPublic());
        SelfUpdate.betaKeys = listOf(BETA.getPublic());
    }

    static void untrust() {
        SelfUpdate.releaseKeys = SelfUpdate.keys(SelfUpdate.RELEASE_KEYS);
        SelfUpdate.betaKeys = SelfUpdate.keys(SelfUpdate.BETA_KEYS);
    }

    static byte[] sign(KeyPair key, String version, byte[] jar) {
        try {
            Signature sign = Signature.getInstance("SHA256withECDSA");
            sign.initSign(key.getPrivate());
            sign.update(SelfUpdate.statement(version, FakeServer.hash("SHA-256", jar)).getBytes(StandardCharsets.UTF_8));
            return sign.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Serves at path.sig jar's signature for version, by the key that signs it (the beta key for a beta), and returns
     * its asset in a GitHub release, after a comma.
     */
    static String asset(FakeApi api, String path, String version, byte[] jar) {
        api.bytes(path + ".sig", sign(SelfUpdate.isBeta(version) ? BETA : RELEASE, version, jar));
        String name = path.substring(path.lastIndexOf('/') + 1);
        return ", {\"name\": \"" + (name.startsWith("evoker") ? name : "evoker.jar") + ".sig\", \"browser_download_url\": \"" + api.base
                + path + ".sig\"}";
    }
}

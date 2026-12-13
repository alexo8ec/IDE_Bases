package com.nexodb.db;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

/** Builds trust for a single connection from an operator-selected CA bundle. */
public final class TlsCertificateAuthority {
    private static final int MAX_BUNDLE_BYTES = 1024 * 1024;

    private TlsCertificateAuthority() {}

    public static SSLContext from(Path file) throws Exception {
        byte[] bundle;
        try (var input = Files.newInputStream(file)) {
            bundle = input.readNBytes(MAX_BUNDLE_BYTES + 1);
        }
        if (bundle.length == 0 || bundle.length > MAX_BUNDLE_BYTES) {
            throw new CertificateException("El archivo de la autoridad TLS está vacío o supera 1 MiB.");
        }
        var certificates = CertificateFactory.getInstance("X.509").generateCertificates(new ByteArrayInputStream(bundle));
        if (certificates.isEmpty()) throw new CertificateException("El archivo no contiene certificados X.509.");
        var trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null, null);
        int index = 0;
        for (var certificate : certificates) {
            if (!(certificate instanceof X509Certificate authority) || authority.getBasicConstraints() < 0) {
                throw new CertificateException("Selecciona el certificado de una autoridad TLS (CA).");
            }
            authority.checkValidity();
            trust.setCertificateEntry("authority-" + index++, authority);
        }
        var factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, factory.getTrustManagers(), null);
        return context;
    }
}

package x.ps;

import android.content.Context;
import android.os.Build;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbStream;

public class AdbManager {
    private static final String KEY_FILE = "prime_adbkey.pk8";
    private static final String CERT_FILE = "prime_adbcert.der";
    private static final String DEVICE_LABEL = "PrimeSensi";
    private static final int MAX_SHELL_BYTES = 64 * 1024;

    private static AdbManager instance;
    private final PrimeAdbConnectionManager manager;

    private AdbManager(Context appContext) throws Exception {
        File keyFile = new File(appContext.getFilesDir(), KEY_FILE);
        File certFile = new File(appContext.getFilesDir(), CERT_FILE);

        PrivateKey privateKey;
        Certificate certificate;

        if (keyFile.exists() && certFile.exists()) {
            byte[] keyBytes = readBytes(keyFile);
            byte[] certBytes = readBytes(certFile);
            privateKey = KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(keyBytes));
            certificate = CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(certBytes));
        } else {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair kp = kpg.generateKeyPair();

            BouncyCastleProvider bcProvider = new BouncyCastleProvider();
            X500Name name = new X500Name("CN=" + DEVICE_LABEL);
            BigInteger serial = BigInteger.valueOf(System.currentTimeMillis());
            Date notBefore = new Date(System.currentTimeMillis() - 86_400_000L);
            Date notAfter = new Date(System.currentTimeMillis() + 10L * 365L * 86_400_000L);

            JcaX509v3CertificateBuilder certBuilder = new JcaX509v3CertificateBuilder(
                    name, serial, notBefore, notAfter, name, kp.getPublic());
            ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA")
                    .setProvider(bcProvider)
                    .build(kp.getPrivate());
            X509CertificateHolder holder = certBuilder.build(signer);
            X509Certificate x509 = new JcaX509CertificateConverter()
                    .setProvider(bcProvider)
                    .getCertificate(holder);

            privateKey = kp.getPrivate();
            certificate = x509;
            writeBytes(keyFile, privateKey.getEncoded());
            writeBytes(certFile, certificate.getEncoded());
        }

        this.manager = new PrimeAdbConnectionManager(privateKey, certificate);
    }

    public static synchronized AdbManager getInstance(Context context) throws Exception {
        if (instance == null) {
            instance = new AdbManager(context.getApplicationContext());
        }
        return instance;
    }

    public synchronized boolean pair(String host, int port, String pairingCode) throws Exception {
        return manager.pair(host, port, pairingCode);
    }

    public synchronized boolean connect(String host, int port) throws Exception {
        return manager.connect(host, port);
    }

    public boolean isConnected() {
        try {
            return manager.isConnected();
        } catch (Throwable t) {
            return false;
        }
    }

    public synchronized void disconnect() {
        try {
            manager.disconnect();
        } catch (Throwable ignored) {}
    }

    public String runShell(String command) throws Exception {
        if (!isConnected()) {
            throw new IOException("Belum terhubung. Lakukan Connect terlebih dahulu.");
        }
        StringBuilder sb = new StringBuilder();
        try (AdbStream stream = manager.openStream("shell:" + command)) {
            InputStream is = stream.openInputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = is.read(buf)) != -1) {
                int take = Math.min(n, MAX_SHELL_BYTES - total);
                if (take > 0) {
                    sb.append(new String(buf, 0, take, StandardCharsets.UTF_8));
                    total += take;
                }
                if (total >= MAX_SHELL_BYTES) {
                    sb.append("\n[Output dipotong di 64 KB]");
                    break;
                }
            }
        }
        return sb.toString();
    }

    private static byte[] readBytes(File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] data = new byte[(int) file.length()];
            int offset = 0;
            while (offset < data.length) {
                int read = fis.read(data, offset, data.length - offset);
                if (read == -1) break;
                offset += read;
            }
            return data;
        }
    }

    private static void writeBytes(File file, byte[] data) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(data);
        }
    }

    private static final class PrimeAdbConnectionManager extends AbsAdbConnectionManager {
        private final PrivateKey privateKey;
        private final Certificate certificate;

        PrimeAdbConnectionManager(PrivateKey privateKey, Certificate certificate) {
            this.privateKey = privateKey;
            this.certificate = certificate;
            setApi(Build.VERSION.SDK_INT);
        }

        @Override
        protected PrivateKey getPrivateKey() {
            return privateKey;
        }

        @Override
        protected Certificate getCertificate() {
            return certificate;
        }

        @Override
        protected String getDeviceName() {
            return DEVICE_LABEL;
        }
    }
}

package com.localtls;

import android.util.Log;
import java.io.ByteArrayInputStream;
import java.security.KeyStore;
import java.security.Provider;
import java.security.Security;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import javax.net.ssl.ManagerFactoryParameters;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.TrustManagerFactorySpi;
import javax.net.ssl.X509TrustManager;

public final class CaInstaller {
    private static final String TAG = "LocalTls";
    private static final String CA_B64 = "MIIDajCCAlKgAwIBAgIUMW0YIFWhTclCGys9bj8x+/os/0AwDQYJKoZIhvcNAQELBQAwOzEgMB4GA1UEAwwXTG9jYWxBcmtuaWdodHMgTG9jYWwgQ0ExFzAVBgNVBAoMDkxvY2FsQXJrbmlnaHRzMB4XDTI2MTIzMTA5MDMzOVoXDTM2MTIyODA5MDMzOVowOzEgMB4GA1UEAwwXTG9jYWxBcmtuaWdodHMgTG9jYWwgQ0ExFzAVBgNVBAoMDkxvY2FsQXJrbmlnaHRzMIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA292cAMs6dQgcMLR351Vu8uaGUNOILus/DLg8nBnQIO0ixEra0C4H12iv06qSeJLTrWKjylGel2G0ssQCJm2wVv5EDHR3SfuDXqSFSLdNKdWvI8RgUPu7CiJPWfWzKq13tIDja75fBp4UfhNGL1VUU6Lm9Am0uRazfeRPv3Otj5ze2Kq8wpCje34QL4DD1yzp+lAH0+0mILpSGj9xX4y29LYUuHKKY5bx/NO4ipYPL1DRRSn/dL5iPk3h+1zoTjPjGxE6kf0gm6Mrkgpba56JoHB/bm3tuDE3S0HG5UxDSs2ur4kJxburp4kJ2m6thykVHDcn6R3Jxc00p1IXluW3AQIDAQABo2YwZDAdBgNVHQ4EFgQUhQc2iqvBq5qdBL5PneXMJRu57cMwHwYDVR0jBBgwFoAUhQc2iqvBq5qdBL5PneXMJRu57cMwEgYDVR0TAQH/BAgwBgEB/wIBADAOBgNVHQ8BAf8EBAMCAQYwDQYJKoZIhvcNAQELBQADggEBAJiAopduoyU3wsJFYLGxQyzkm1p5hatAqSOMGEUukAL7QdCNom110a5IX9Fvv4IjGKCtgjqfteG/2PPstjVzo9bH+bbWTyrHvQlfPAL79/KNznHsCGiTLtXdng1uqHWU0AFozV7/r5ui6JpIXoXsjftyO4WI4Av3JwzptLH7AhT3UqrpHIFQmv+7a6BkC2qcXQvz0MDrzgiugWKmmqdBwmHEb6PJH0n8eBS0HF9vZNClHo5aqwnTpNp23lFi7bHDi/xMswzmsBZE+EXNFz44p+nf8Ip2feFIgfwFi7PS1edKtKOZla8hpWTgyRYvm2//oOyWVVb64s8mJCD2H9hV42I=";

    private static volatile X509TrustManager sBase;
    private static volatile X509Certificate sExtra;
    private static boolean sInstalled;

    public static synchronized void install() {
        if (sInstalled) return;
        sInstalled = true;
        try {
            try {
                TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                tmf.init((KeyStore) null);
                for (TrustManager tm : tmf.getTrustManagers()) {
                    if (tm instanceof X509TrustManager) { sBase = (X509TrustManager) tm; break; }
                }
            } catch (Throwable t) {
                Log.w(TAG, "base trust manager unavailable", t);
            }
            try {
                byte[] der = android.util.Base64.decode(CA_B64, android.util.Base64.DEFAULT);
                CertificateFactory cf = CertificateFactory.getInstance("X.509");
                sExtra = (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(der));
            } catch (Throwable t) {
                Log.e(TAG, "failed to parse bundled CA", t);
                return;
            }
            Provider p = new LocalProvider();
            int pos = Security.insertProviderAt(p, 1);
            Log.i(TAG, "provider inserted at " + pos + " base=" + (sBase != null) + " ca=" + sExtra.getSubjectX500Principal());
        } catch (Throwable t) {
            Log.e(TAG, "install failed", t);
        }
    }

    static final class LocalProvider extends Provider {
        LocalProvider() {
            super("LocalArknightsCA", 1.0d, "LocalArknights local CA trust provider");
            put("TrustManagerFactory.PKIX", CaTmfSpi.class.getName());
            put("TrustManagerFactory.X509", CaTmfSpi.class.getName());
        }
    }

    public static final class CaTmfSpi extends TrustManagerFactorySpi {
        @Override protected void engineInit(KeyStore ks) { }
        @Override protected void engineInit(ManagerFactoryParameters spec) { }
        @Override protected TrustManager[] engineGetTrustManagers() {
            return new TrustManager[] { new WrapTm() };
        }
    }

    static final class WrapTm implements X509TrustManager {
        private static boolean chainedToLocalCa(X509Certificate[] chain) {
            X509Certificate ca = sExtra;
            if (ca == null || chain == null || chain.length == 0) return false;
            try {
                X509Certificate cur = chain[0];
                cur.checkValidity();
                if (cur.getIssuerX500Principal().equals(ca.getSubjectX500Principal())) {
                    cur.verify(ca.getPublicKey());
                    return true;
                }
                for (int i = 1; i < chain.length; i++) {
                    chain[i - 1].verify(chain[i].getPublicKey());
                    chain[i].checkValidity();
                    if (chain[i].equals(ca)) return true;
                    if (chain[i].getIssuerX500Principal().equals(ca.getSubjectX500Principal())) {
                        chain[i].verify(ca.getPublicKey());
                        return true;
                    }
                }
            } catch (Throwable ignore) {
            }
            return false;
        }
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            if (chainedToLocalCa(chain)) return;
            X509TrustManager b = sBase;
            if (b != null) b.checkClientTrusted(chain, authType);
            else throw new CertificateException("untrusted client certificate");
        }
        @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            if (chainedToLocalCa(chain)) return;
            X509TrustManager b = sBase;
            if (b != null) { b.checkServerTrusted(chain, authType); return; }
            throw new CertificateException("no base trust manager");
        }
        @Override public X509Certificate[] getAcceptedIssuers() {
            X509TrustManager b = sBase;
            X509Certificate[] baseArr = b != null ? b.getAcceptedIssuers() : new X509Certificate[0];
            X509Certificate extra = sExtra;
            if (extra == null) return baseArr;
            X509Certificate[] out = new X509Certificate[baseArr.length + 1];
            System.arraycopy(baseArr, 0, out, 0, baseArr.length);
            out[baseArr.length] = extra;
            return out;
        }
    }
}

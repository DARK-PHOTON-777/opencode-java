package effect4j;

import static org.assertj.core.api.Assertions.*;

import java.util.Properties;
import org.junit.jupiter.api.Test;

class NetDefaultsTest {

    @Test
    void windowsGetsSystemProxiesAndWindowsTrustStore() {
        Properties p = new Properties();
        NetDefaults.apply(p, "Windows 11", null);
        assertThat(p.getProperty("java.net.useSystemProxies")).isEqualTo("true");
        assertThat(p.getProperty("javax.net.ssl.trustStoreType")).isEqualTo("Windows-ROOT");
        assertThat(p.getProperty("javax.net.ssl.trustStore")).isEqualTo("NONE");
    }

    @Test
    void otherPlatformsOnlyGetSystemProxies() {
        Properties p = new Properties();
        NetDefaults.apply(p, "Linux", null);
        assertThat(p.getProperty("java.net.useSystemProxies")).isEqualTo("true");
        assertThat(p).doesNotContainKeys("javax.net.ssl.trustStoreType", "javax.net.ssl.trustStore");
    }

    @Test
    void explicitTrustStoreIsKept() {
        Properties p = new Properties();
        p.setProperty("javax.net.ssl.trustStore", "C:/corp/trust.jks");
        NetDefaults.apply(p, "Windows 11", null);
        assertThat(p.getProperty("javax.net.ssl.trustStore")).isEqualTo("C:/corp/trust.jks");
        assertThat(p).doesNotContainKey("javax.net.ssl.trustStoreType");
    }

    @Test
    void explicitProxyIsKept() {
        Properties p = new Properties();
        p.setProperty("https.proxyHost", "proxy.corp");
        NetDefaults.apply(p, "Windows 11", null);
        assertThat(p).doesNotContainKey("java.net.useSystemProxies");
    }

    @Test
    void explicitSystemProxiesFalseIsKept() {
        Properties p = new Properties();
        p.setProperty("java.net.useSystemProxies", "false");
        NetDefaults.apply(p, "Windows 11", null);
        assertThat(p.getProperty("java.net.useSystemProxies")).isEqualTo("false");
    }

    @Test
    void optOutByPropertyOrEnvironmentChangesNothing() {
        Properties byProp = new Properties();
        byProp.setProperty(NetDefaults.OPT_OUT_PROPERTY, "false");
        NetDefaults.apply(byProp, "Windows 11", null);
        assertThat(byProp).containsOnlyKeys(NetDefaults.OPT_OUT_PROPERTY);

        Properties byEnv = new Properties();
        NetDefaults.apply(byEnv, "Windows 11", "false");
        assertThat(byEnv).isEmpty();
    }
}

# The SDK's Ktor/Netty server probes optional OpenSSL, diagnostics and logging
# integrations. Android does not ship these backends; the server uses JSSE.
-dontwarn io.netty.internal.tcnative.**
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
-dontwarn jdk.jfr.**
-dontwarn org.apache.log4j.**
-dontwarn org.apache.logging.log4j.**
-dontwarn reactor.blockhound.integration.BlockHoundIntegration
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.FileDescriptor;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.Arrays;

/**
 * Minimal IPv6 Router Advertisement sender for a manually managed tethering
 * prefix. Android only enables built-in IPv6 tethering for cellular upstreams,
 * so Wi-Fi hotspot clients need this small downstream RA source.
 */
public final class HotspotRaDaemon {
    private static final int ICMP6_ROUTER_ADVERTISEMENT = 134;
    // RFC 4861 requires Router Advertisements to use IP Hop Limit 255.
    // Windows accepts the sender as a router with any hop limit, but ignores
    // the prefix information unless this check passes.
    private static final int ND_IPV6_HOPS = 255;
    private static final int ROUTER_LIFETIME_SECONDS = 1800;
    private static final int PREFIX_VALID_SECONDS = 86400;
    private static final int PREFIX_PREFERRED_SECONDS = 43200;
    private static final int ADVERTISEMENT_INTERVAL_MS = 2000;
    private static final int MTU = 1280;

    public static void main(String[] args) throws Exception {
        String iface = args.length > 0 ? args[0] : "wlan1";
        String prefix = args.length > 1 ? args[1] : "fd42:7666:18a0::";
        int slash = prefix.indexOf('/');
        if (slash >= 0) {
            prefix = prefix.substring(0, slash);
        }

        NetworkInterface networkInterface = NetworkInterface.getByName(iface);
        if (networkInterface == null) {
            throw new IllegalArgumentException("interface not found: " + iface);
        }
        int ifIndex = networkInterface.getIndex();
        byte[] prefixBytes = InetAddress.getByName(prefix).getAddress();
        if (prefixBytes.length != 16) {
            throw new IllegalArgumentException("not an IPv6 prefix: " + prefix);
        }
        byte[] mac = networkInterface.getHardwareAddress();
        if (mac == null || mac.length != 6) {
            throw new IllegalArgumentException("invalid MAC for " + iface);
        }
        Inet6Address linkLocal = null;
        for (InterfaceAddress address : networkInterface.getInterfaceAddresses()) {
            InetAddress candidate = address.getAddress();
            if (candidate instanceof Inet6Address && candidate.isLinkLocalAddress()) {
                linkLocal = (Inet6Address) candidate;
                break;
            }
        }

        byte[] packet = buildRouterAdvertisement(prefixBytes, mac);
        Inet6Address allNodes = Inet6Address.getByAddress(
                null,
                new byte[]{
                        (byte) 0xff, 0x02, 0, 0, 0, 0, 0, 0,
                        0, 0, 0, 0, 0, 0, 0, 1
                },
                ifIndex);

        FileDescriptor fd = Os.socket(
                OsConstants.AF_INET6,
                OsConstants.SOCK_RAW,
                OsConstants.IPPROTO_ICMPV6);
        try {
            if (linkLocal != null) {
                // RFC 4861 requires Router Advertisements to originate from a
                // link-local address. Without an explicit bind Linux can choose
                // the manual ULA address, which Windows ignores.
                Os.bind(fd, new InetSocketAddress(linkLocal, 0));
            }
            Os.setsockoptInt(
                    fd, OsConstants.IPPROTO_IPV6, OsConstants.IPV6_MULTICAST_IF, ifIndex);
            Os.setsockoptInt(
                    fd, OsConstants.IPPROTO_IPV6, OsConstants.IPV6_MULTICAST_HOPS,
                    ND_IPV6_HOPS);
            Os.setsockoptInt(
                    fd, OsConstants.IPPROTO_IPV6, OsConstants.IPV6_UNICAST_HOPS,
                    ND_IPV6_HOPS);
            try {
                // Linux normally computes the ICMPv6 checksum for raw ICMPv6 sockets.
                Os.setsockoptInt(
                        fd, OsConstants.IPPROTO_IPV6, OsConstants.IPV6_CHECKSUM, 2);
            } catch (ErrnoException ignored) {
                // The kernel may reject an explicit checksum offset when it is automatic.
            }

            System.out.println(
                    "ra daemon started iface=" + iface
                            + " ifindex=" + ifIndex
                            + " prefix=" + prefix);
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    int sent = Os.sendto(
                            fd, packet, 0, packet.length, 0, allNodes, 0);
                    if (sent != packet.length) {
                        throw new IllegalStateException("short RA send: " + sent);
                    }
                } catch (ErrnoException error) {
                    System.err.println("RA send failed: " + error.getMessage());
                }
                Thread.sleep(ADVERTISEMENT_INTERVAL_MS);
            }
        } finally {
            Os.close(fd);
        }
    }

    private static byte[] buildRouterAdvertisement(byte[] prefix, byte[] mac) {
        byte[] packet = new byte[64];
        int offset = 0;

        packet[offset++] = (byte) ICMP6_ROUTER_ADVERTISEMENT;
        packet[offset++] = 0;
        offset += 2; // checksum
        packet[offset++] = (byte) 64; // current hop limit
        packet[offset++] = 0; // flags
        putUnsignedShort(packet, offset, ROUTER_LIFETIME_SECONDS);
        offset += 2;
        putUnsignedInt(packet, offset, 0); // reachable time
        offset += 4;
        putUnsignedInt(packet, offset, 0); // retransmit timer
        offset += 4;

        packet[offset++] = 1; // source link-layer address
        packet[offset++] = 1;
        System.arraycopy(mac, 0, packet, offset, mac.length);
        offset += mac.length;

        packet[offset++] = 3; // prefix information
        packet[offset++] = 4;
        packet[offset++] = (byte) 64;
        packet[offset++] = (byte) 0xc0; // on-link + autonomous
        putUnsignedInt(packet, offset, PREFIX_VALID_SECONDS);
        offset += 4;
        putUnsignedInt(packet, offset, PREFIX_PREFERRED_SECONDS);
        offset += 4;
        putUnsignedInt(packet, offset, 0);
        offset += 4;
        System.arraycopy(prefix, 0, packet, offset, prefix.length);
        offset += prefix.length;

        packet[offset++] = 5; // MTU
        packet[offset++] = 1;
        offset += 2;
        putUnsignedInt(packet, offset, MTU);
        offset += 4;

        if (offset != packet.length) {
            return Arrays.copyOf(packet, offset);
        }
        return packet;
    }

    private static void putUnsignedShort(byte[] target, int offset, int value) {
        target[offset] = (byte) ((value >>> 8) & 0xff);
        target[offset + 1] = (byte) (value & 0xff);
    }

    private static void putUnsignedInt(byte[] target, int offset, long value) {
        target[offset] = (byte) ((value >>> 24) & 0xff);
        target[offset + 1] = (byte) ((value >>> 16) & 0xff);
        target[offset + 2] = (byte) ((value >>> 8) & 0xff);
        target[offset + 3] = (byte) (value & 0xff);
    }

    private HotspotRaDaemon() {}
}

package app.junivpn

import android.net.VpnService

/**
 * Service declaration and permission foundation only.
 *
 * Do not establish a TUN interface until libXray is wired to consume its fd.
 * Creating a TUN without a packet-forwarding engine would blackhole device traffic.
 */
class JuniVpnService : VpnService()

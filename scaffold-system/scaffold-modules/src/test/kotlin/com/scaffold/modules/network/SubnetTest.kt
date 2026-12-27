package com.scaffold.modules.network

import com.scaffold.modules.network.domain.Subnet
import com.scaffold.modules.network.domain.formatIp
import com.scaffold.modules.network.domain.parseIp
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class SubnetTest {

    private fun subnet(text: String) = checkNotNull(Subnet.parse(text))

    @Test
    fun parsesOnlyCompleteIpv4Subnets() {
        assertThat(subnet("10.1.2.3/24").toString()).isEqualTo("10.1.2.0/24")
        assertThat(subnet("192.168.255.255/16").toString()).isEqualTo("192.168.0.0/16")
        assertThat(listOf("", "10.1.2.0", "10.1.2/24", "10.1.2.256/24", "10.1.2.0/33", "10.1.2.0/", "10.1.2.0/2x", "a.b.c.d/24", "fd00::/64", "10.1.2.0/24/8", " 10.1.2.0/24").mapNotNull(Subnet::parse)).isEmpty()
        assertThat(formatIp(checkNotNull(parseIp("255.255.255.254")))).isEqualTo("255.255.255.254")
    }

    /** 桌面从前面取固定地址，新设备从后一半自动分配。 */
    @Test
    fun splitsAddressesBetweenDesktopsAndDevices() {
        val subnet = subnet("10.1.2.0/24")
        assertThat(formatIp(subnet.hosts.first)).isEqualTo("10.1.2.1")
        assertThat(formatIp(subnet.hosts.last)).isEqualTo("10.1.2.254")
        assertThat(formatIp(subnet.pool.first)).isEqualTo("10.1.2.128")
        assertThat(formatIp(subnet.pool.last)).isEqualTo("10.1.2.254")
        assertThat(subnet("10.0.0.16/28").run { listOf(hosts.first, hosts.last, pool.first, pool.last).map(::formatIp) })
            .containsExactly("10.0.0.17", "10.0.0.30", "10.0.0.24", "10.0.0.30")
    }

    @Test
    fun detectsOverlaps() {
        assertThat(subnet("10.1.0.0/16").overlaps(subnet("10.1.200.0/24"))).isTrue()
        assertThat(subnet("10.1.200.0/24").overlaps(subnet("10.1.0.0/16"))).isTrue()
        assertThat(subnet("10.1.2.0/24").overlaps(subnet("10.1.3.0/24"))).isFalse()
    }
}

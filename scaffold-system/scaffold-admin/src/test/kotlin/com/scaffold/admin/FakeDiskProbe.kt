package com.scaffold.admin

import com.scaffold.modules.alert.service.Disk
import com.scaffold.modules.alert.service.DiskProbe
import org.springframework.context.annotation.Primary
import org.springframework.stereotype.Component

/** 测试用的磁盘：剩余空间由测试指定，与运行测试的电脑无关。 */
@Primary
@Component
class FakeDiskProbe : DiskProbe {

    @Volatile
    var freeGb = 500.0

    override fun disks(): List<Disk> = listOf(Disk("d1", "备份所在的磁盘", (freeGb * (1L shl 30)).toLong()))
}

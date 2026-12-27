package com.scaffold.modules.network.mapper

import com.scaffold.modules.network.domain.NetworkDesktop
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Select

@Mapper
interface VirtualNetworkMapper {

    @Select("SELECT id, instance_name AS name, network_id, network_member AS member FROM desktop_instance WHERE deleted = 0 AND network_id IS NOT NULL ORDER BY id")
    fun selectDesktops(): List<NetworkDesktop>
}

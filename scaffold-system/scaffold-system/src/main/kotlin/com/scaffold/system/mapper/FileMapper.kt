package com.scaffold.system.mapper

import com.scaffold.common.domain.DateRange
import com.scaffold.common.domain.OrderBy
import org.apache.ibatis.annotations.Delete
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Options
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select

@Mapper
interface FileMapper {

    @Insert(
        """
        INSERT INTO sys_file (original_name, storage_name, url, content_type, size, create_by, update_by)
        VALUES (#{row.name}, #{row.storageName}, #{row.url}, #{row.contentType}, #{row.size}, #{operator}, #{operator})
        """
    )
    @Options(useGeneratedKeys = true, keyProperty = "row.id", keyColumn = "id")
    fun insertFile(@Param("row") row: MutableMap<String, Any?>, @Param("operator") operator: String): Int

    @Select("SELECT original_name FROM sys_file WHERE storage_name = #{storageName}")
    fun selectOriginalName(@Param("storageName") storageName: String): String?

    @Select("SELECT storage_name FROM sys_file WHERE id = #{id}")
    fun selectStorageName(@Param("id") id: Long): String?

    @Delete("DELETE FROM sys_file WHERE id = #{id}")
    fun deleteFile(@Param("id") id: Long): Int

    @Select("<script>SELECT COUNT(*) FROM sys_file f $FILTER</script>")
    fun countFiles(@Param("keyword") keyword: String?, @Param("range") range: DateRange): Long

    @Select(
        """
        <script>
        SELECT f.id,
               f.original_name AS name,
               f.url,
               f.content_type AS "contentType",
               f.size,
               f.create_by AS "createBy",
               to_char(f.create_time, 'YYYY-MM-DD HH24:MI') AS "createTime"
        FROM sys_file f
        $FILTER
        ORDER BY ${'$'}{orderBy.sql}
        LIMIT #{pageSize} OFFSET #{offset}
        </script>
        """
    )
    fun selectFiles(
        @Param("keyword") keyword: String?,
        @Param("range") range: DateRange,
        @Param("orderBy") orderBy: OrderBy,
        @Param("offset") offset: Int,
        @Param("pageSize") pageSize: Int,
    ): List<Map<String, Any?>>

    companion object {
        private const val FILTER = """
        <where>
          <if test="keyword != null and keyword != ''">
          AND (f.original_name ILIKE CONCAT('%', #{keyword}, '%') OR f.create_by ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="range.startDate != null">AND f.create_time &gt;= #{range.startDate}</if>
          <if test="range.endDate != null">AND f.create_time &lt; #{range.dayAfterEnd}</if>
        </where>
        """
    }
}

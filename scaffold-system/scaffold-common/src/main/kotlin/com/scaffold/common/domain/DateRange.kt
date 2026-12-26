package com.scaffold.common.domain

import org.springframework.format.annotation.DateTimeFormat
import java.time.LocalDate

/**
 * 列表的日期区间筛选，两端都包含，均可不传；作为 Controller 参数时直接绑定查询参数。
 * SQL 写法：`col >= #{range.startDate}` 与 `col < #{range.dayAfterEnd}`，不对列做函数运算，可以用上索引。
 *
 * @property startDate 开始日期（yyyy-MM-dd）
 * @property endDate 结束日期（yyyy-MM-dd）
 */
data class DateRange(
    @param:DateTimeFormat(iso = DateTimeFormat.ISO.DATE) val startDate: LocalDate? = null,
    @param:DateTimeFormat(iso = DateTimeFormat.ISO.DATE) val endDate: LocalDate? = null,
) {

    /** 结束日期的次日零点，作为不包含的上界。 */
    val dayAfterEnd: LocalDate? get() = endDate?.plusDays(1)
}

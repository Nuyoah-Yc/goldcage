package com.scaffold.framework.web

import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.ExcelColumn
import com.scaffold.common.util.ExcelRow
import org.springframework.transaction.interceptor.TransactionAspectSupport

/**
 * 导入结果。
 *
 * @property total 文件中的数据行数
 * @property imported 实际写入的行数；有错误时为 0
 * @property errorCount 有错误的行数
 * @property errors 错误明细，最多返回前 100 行
 */
data class ImportResult(val total: Int, val imported: Int, val errorCount: Int, val errors: List<ImportError>)

/**
 * 一行的导入错误。
 *
 * @property row 表格行号
 * @property message 错误原因
 */
data class ImportError(val row: Int, val message: String)

private const val MAX_REPORTED_ERRORS = 100

/**
 * 逐行导入：先校验必填与长度，再交给 [save] 写入。[save] 抛出的业务异常记为该行的错误，继续检查后面的行。
 * 只要有一行出错就整批回滚，不会只导入一部分。必须在 `@Transactional` 方法内调用。
 */
fun importRows(rows: List<ExcelRow>, columns: List<ExcelColumn>, save: (ExcelRow) -> Unit): ImportResult {
    val errors = rows.mapNotNull { row ->
        val problem = row.problemOf(columns) ?: try {
            save(row)
            null
        } catch (error: BusinessException) {
            error.message
        }
        problem?.let { ImportError(row.number, it) }
    }
    if (errors.isNotEmpty()) {
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly()
    }
    return ImportResult(rows.size, if (errors.isEmpty()) rows.size else 0, errors.size, errors.take(MAX_REPORTED_ERRORS))
}

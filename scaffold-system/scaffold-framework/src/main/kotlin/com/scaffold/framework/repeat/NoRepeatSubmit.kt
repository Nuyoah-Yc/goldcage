package com.scaffold.framework.repeat

/**
 * 防重复提交：同一用户对同一接口提交相同内容，前一次尚未结束或刚成功不久时拒绝后一次。
 * 前一次失败时立即放开，用户改正后可以马上重试。用在新增、导入等重复执行会产生多条数据的接口上。
 *
 * @property seconds 成功后继续拦截的秒数
 * @property message 拦截时的提示
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class NoRepeatSubmit(
    val seconds: Long = 3,
    val message: String = "请勿重复提交",
)

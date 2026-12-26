package com.scaffold.framework.datascope

/** 数据权限注解：标注的方法执行期间可通过 [DataScopeContext.current] 取得当前用户的数据范围。 */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class DataScope

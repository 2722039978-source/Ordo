package com.ordo.app.feature.importer.format

internal enum class QiangzhiBlock(val message: String) {
    Evaluation("评教未完成，不能查看课表！"),
    Unpublished("课表暂未公布，不能查看课表！"),
    Empty("该学期课表只有表头和备注，请确认课表已公布且已完成评教。");

    companion object {
        fun fromAlert(message: String): QiangzhiBlock? = when {
            "评教未完成" in message && "不能查看课表" in message -> Evaluation
            "课表暂未公布" in message && "不能查看课表" in message -> Unpublished
            else -> null
        }

        fun fromScripts(scripts: List<String>): QiangzhiBlock? = scripts.asSequence().flatMap {
            Regex("""\balert\(\s*(['"])([^'"\r\n]{1,100})\1\s*\)""").findAll(it)
        }.mapNotNull { fromAlert(it.groupValues[2]) }.distinct().toList().singleOrNull()
    }
}

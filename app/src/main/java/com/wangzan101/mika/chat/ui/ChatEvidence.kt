package com.wangzan101.mika.chat.ui

/**
 * 结果卡片上的回答和依据文字,只从这里取。新的回答不带依据段(来源由代码从证据账本里找,见 [SourceScreen]);
 * in old run records and conversation files the model's own trailing "Evidence:" section is still split out as before. When [evidence] is given it is used directly.
 */
fun answerParts(answer: String, evidence: String? = null): Pair<String, String?> =
    evidence?.trim()?.takeIf { it.isNotEmpty() }?.let { answer.trim() to it } ?: splitEvidence(answer)

/** 运行记录里网页那一屏的「地方」写成「网站 <域名>」。 */
internal const val SITE_PREFIX = "网站 "

/**
 * Splits an answer into "conclusion" and "evidence". In old run records and conversation files the answer's last section starts with "Evidence:";
 * the model does not always comply, so "proof / source" written after the end of a sentence is recognized too, and everything after it counts as evidence.
 * When nothing is recognized the whole text is the conclusion and no "source" is shown under the answer.
 */
fun splitEvidence(answer: String): Pair<String, String?> {
    val m = EVIDENCE.find(answer) ?: return answer.trim() to null
    val evidence = answer.substring(m.range.last + 1).trim()
    val main = answer.substring(0, m.range.first + m.groupValues[1].length).trim()
    if (evidence.isEmpty() || main.isEmpty()) return answer.trim() to null
    return main to evidence
}

// At a paragraph start or after end-of-sentence punctuation, optionally preceded by markdown prefixes such as **, #, -
private val EVIDENCE = Regex("""(^|\n|[。.!！?？]\s*)[\s*#>\-]*\**(?:依据|证据|来源|Basis|Evidence|Sources|Source)\**\s*[:：]\**""")

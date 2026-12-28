package com.wangzan101.mika.core.model.usage

import com.wangzan101.mika.core.model.Usage
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames
import okhttp3.OkHttpClient
import java.math.BigDecimal
import java.time.Instant

/**
 * Cost estimate for one task: [min]–[max] in [currency] at original precision (a range when the bucket is uncertain); the amount is null when there is nothing to estimate;
 * [partial]: some calls were not counted (no usage reported, model missing from the price table, provider has no prices, ...).
 * Legacy records only have DeepSeek's CNY amounts (minCny / maxCny); read them as before.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class TaskCost(
    @JsonNames("minCny") val min: String? = null,
    @JsonNames("maxCny") val max: String? = null,
    val partial: Boolean = false,
    val currency: String = "CNY",
)

/** Unit prices per million tokens: cache-hit input, cache-miss input, output. */
data class Rates(val hit: BigDecimal, val miss: BigDecimal, val output: BigDecimal) {
    fun cost(hitTokens: Long, missTokens: Long, outputTokens: Long): BigDecimal =
        (hit * hitTokens.toBigDecimal() + miss * missTokens.toBigDecimal() + output * outputTokens.toBigDecimal()).movePointLeft(6)
}

/** A price table: the lowest and highest unit prices a model may have in a bucket ([Tariff.bucket]); null if the model is absent. */
fun interface PriceTable {
    fun rates(model: String, bucket: Int): Pair<Rates, Rates>?
}

/**
 * How a provider is priced: which endpoint URLs it accepts, which currency it uses, which pricing bucket a call time falls into (same bucket, same price range), and where its price table comes from.
 * To add a new provider, implement this and register it in [Tariffs.all].
 */
interface Tariff {
    val id: String
    val currency: String
    /** [baseUrl] is this provider's official endpoint (only official URLs match: relay prices differ). */
    fun matches(baseUrl: String): Boolean
    fun bucket(time: Instant): Int = 0
    /** Source of the price table; null when it cannot be read. */
    fun source(http: OkHttpClient): PriceSource
}

fun interface PriceSource {
    suspend fun table(): PriceTable?
}

object Tariffs {
    val all: List<Tariff> = listOf(DeepSeekTariff)

    fun forEndpoint(baseUrl: String): Tariff? = all.firstOrNull { it.matches(baseUrl) }
}

/** Price table sources for each provider, one per process (each cached). */
class PriceBook(http: OkHttpClient) {
    private val sources = Tariffs.all.associate { it.id to it.source(http) }

    suspend fun table(tariffId: String): PriceTable? = sources[tariffId]?.table()
}

/** Usage of one task: only accumulates numbers by tariff, model and bucket; no per-call data is kept for long tasks. */
class RunCost {
    private data class Key(val tariff: String, val model: String, val bucket: Int)
    private data class Tokens(var hit: Long = 0, var miss: Long = 0, var output: Long = 0)
    private val calls = mutableMapOf<Key, Tokens>()
    private var currency: String? = null
    private val tariffs = linkedSetOf<String>()
    private var partial = false

    /** [tariff] is null: the provider of this call has no prices, so it is recorded as not counted. */
    @Synchronized
    internal fun add(tariff: Tariff?, model: String, time: Instant, usage: Usage?, httpAttempts: Int) {
        if (httpAttempts <= 0) return
        if (tariff == null) {
            partial = true
            return
        }
        // A task totals in one currency only; calls in other currencies count as not counted
        if (currency != null && currency != tariff.currency) {
            partial = true
            return
        }
        currency = tariff.currency
        tariffs += tariff.id
        if (httpAttempts > 1) partial = true
        if (usage == null || usage.outputTokens < 0 || usage.cachedInputTokens !in 0..usage.inputTokens) {
            partial = true
            return
        }
        val tokens = calls.getOrPut(Key(tariff.id, model, tariff.bucket(time))) { Tokens() }
        tokens.hit += usage.cachedInputTokens.toLong()
        tokens.miss += (usage.inputTokens - usage.cachedInputTokens).toLong()
        tokens.output += usage.outputTokens.toLong()
    }

    /** Tariffs that have counted usage (their price tables need to be fetched). */
    @Synchronized
    fun tariffsWithUsage(): Set<String> = calls.keys.mapTo(linkedSetOf()) { it.tariff }

    /** [tables]: tariff → price table (null if unavailable). Null when no provider with prices was used. */
    @Synchronized
    fun estimate(tables: Map<String, PriceTable?>): TaskCost? {
        val unit = currency ?: return null
        var low: BigDecimal? = null
        var high: BigDecimal? = null
        var incomplete = partial
        for ((key, tokens) in calls) {
            val rates = tables[key.tariff]?.rates(key.model, key.bucket)
            if (rates == null) {
                incomplete = true
                continue
            }
            val a = rates.first.cost(tokens.hit, tokens.miss, tokens.output)
            val b = rates.second.cost(tokens.hit, tokens.miss, tokens.output)
            low = (low ?: BigDecimal.ZERO) + minOf(a, b)
            high = (high ?: BigDecimal.ZERO) + maxOf(a, b)
        }
        return TaskCost(low?.stripTrailingZeros()?.toPlainString(), high?.stripTrailingZeros()?.toPlainString(), incomplete, unit)
    }
}

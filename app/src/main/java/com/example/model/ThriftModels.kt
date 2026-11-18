package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.net.URLEncoder
import kotlin.math.roundToInt

enum class ItemCondition(
    val label: String,
    val shortLabel: String,
    val multiplier: Double,
    val guide: String
) {
    MINT(
        label = "Mint / New",
        shortLabel = "Mint",
        multiplier = 1.25,
        guide = "Unused, sealed, or flawless collector grade with original packaging/tags."
    ),
    EXCELLENT(
        label = "Excellent",
        shortLabel = "Excellent",
        multiplier = 1.05,
        guide = "Lightly used, clean, zero structural flaws, minimal surface wear."
    ),
    GOOD(
        label = "Good",
        shortLabel = "Good",
        multiplier = 0.85,
        guide = "Normal honest wear for its age, fully functional and presentable."
    ),
    FAIR(
        label = "Fair",
        shortLabel = "Fair",
        multiplier = 0.60,
        guide = "Visible scratches, minor chips, fading, or missing non-essential parts."
    ),
    PARTS(
        label = "For Parts / As-Is",
        shortLabel = "Parts",
        multiplier = 0.32,
        guide = "Untested, damaged, or salvageable for parts/restoration only."
    );

    companion object {
        fun fromRaw(raw: String?): ItemCondition =
            entries.firstOrNull { it.name == raw } ?: GOOD
    }
}

enum class ResellChannel(
    val label: String,
    val shortLabel: String,
    val channelMultiplier: Double,
    val feeRate: Double,
    val negotiationBuffer: Double,
    val strategyNote: String
) {
    SECOND_HAND(
        label = "Second Hand",
        shortLabel = "Second Hand",
        channelMultiplier = 0.62,
        feeRate = 0.15,
        negotiationBuffer = 0.08,
        strategyNote = "Priced for local consignment shops, thrift booths, Poshmark, or Mercari buyers expecting steady value."
    ),
    EBAY(
        label = "eBay",
        shortLabel = "eBay",
        channelMultiplier = 1.00,
        feeRate = 0.1325,
        negotiationBuffer = 0.10,
        strategyNote = "Captures national collector demand; accounts for ~13.25% final value fees and Best Offer wiggle room."
    ),
    YARD_SALE(
        label = "Yard Sale / Garage Sale",
        shortLabel = "Yard Sale",
        channelMultiplier = 0.34,
        feeRate = 0.0,
        negotiationBuffer = 0.20,
        strategyNote = "Zero fees and fast cash turnover; priced attractively for morning bargain hunters and bundle haggling."
    ),
    MARKETPLACE(
        label = "Marketplace",
        shortLabel = "Marketplace",
        channelMultiplier = 0.72,
        feeRate = 0.0,
        negotiationBuffer = 0.15,
        strategyNote = "Local cash/pickup sweet spot (Facebook Marketplace / OfferUp) with room for typical local offers."
    );

    companion object {
        fun fromRaw(raw: String?): ResellChannel =
            entries.firstOrNull { it.name == raw } ?: EBAY
    }
}

enum class FindStatus(val label: String) {
    APPRAISED("Appraised"),
    LISTED("Listed"),
    SOLD("Sold");

    companion object {
        fun fromRaw(raw: String?): FindStatus =
            entries.firstOrNull { it.name == raw } ?: APPRAISED
    }
}

data class ResellRecommendation(
    val channel: ResellChannel,
    val condition: ItemCondition,
    val listPrice: Double,
    val minimumAcceptPrice: Double,
    val estimatedFees: Double,
    val estimatedNetAfterFees: Double,
    val estimatedProfit: Double,
    val rationale: String
)

object ResellPriceEngine {
    fun calculate(
        baseFairMarketValue: Double,
        condition: ItemCondition,
        channel: ResellChannel,
        purchaseCost: Double = 0.0
    ): ResellRecommendation {
        val safeBase = baseFairMarketValue.coerceAtLeast(0.0)
        val rawTarget = safeBase * condition.multiplier * channel.channelMultiplier
        val listPrice = smartRoundPrice(rawTarget, channel)
        val minPrice = smartRoundPrice((listPrice * (1.0 - channel.negotiationBuffer)).coerceAtLeast(1.0), channel)
        val fees = (listPrice * channel.feeRate * 100.0).roundToInt() / 100.0
        val netAfterFees = ((listPrice - fees) * 100.0).roundToInt() / 100.0
        val profit = ((netAfterFees - purchaseCost.coerceAtLeast(0.0)) * 100.0).roundToInt() / 100.0

        val rationale = buildString {
            append("${condition.shortLabel} grade (${(condition.multiplier * 100).roundToInt()}% value) ")
            append("on ${channel.label}. ")
            if (channel.feeRate > 0.0) {
                append("Includes ~${(channel.feeRate * 100).roundToInt()}% platform fee estimate. ")
            } else {
                append("No platform selling fees for cash/local pickup. ")
            }
            append("Accept offers down to $${formatCompactCurrency(minPrice)}.")
        }

        return ResellRecommendation(
            channel = channel,
            condition = condition,
            listPrice = listPrice,
            minimumAcceptPrice = minPrice,
            estimatedFees = fees,
            estimatedNetAfterFees = netAfterFees,
            estimatedProfit = profit,
            rationale = rationale
        )
    }

    private fun smartRoundPrice(raw: Double, channel: ResellChannel): Double {
        if (raw <= 0.0) return 0.0
        return when (channel) {
            ResellChannel.YARD_SALE -> {
                when {
                    raw < 3.0 -> raw.roundToInt().coerceAtLeast(1).toDouble()
                    raw < 20.0 -> ((raw / 1.0).roundToInt()).toDouble()
                    else -> (((raw / 5.0).roundToInt()) * 5).toDouble()
                }
            }
            ResellChannel.EBAY -> {
                val whole = raw.roundToInt().coerceAtLeast(2)
                if (whole >= 15) whole - 0.01 else whole.toDouble()
            }
            ResellChannel.SECOND_HAND, ResellChannel.MARKETPLACE -> {
                when {
                    raw < 10.0 -> raw.roundToInt().coerceAtLeast(1).toDouble()
                    raw < 50.0 -> ((raw / 2.0).roundToInt() * 2).toDouble()
                    else -> ((raw / 5.0).roundToInt() * 5).toDouble()
                }
            }
        }
    }
}

fun formatCurrency(amount: Double): String {
    val cents = (amount * 100.0).roundToInt()
    val absCents = kotlin.math.abs(cents)
    val dollars = absCents / 100
    val rem = absCents % 100
    val prefix = if (cents < 0) "-$" else "$"
    return if (rem == 0) "$prefix$dollars" else "$prefix$dollars.${rem.toString().padStart(2, '0')}"
}

fun formatCompactCurrency(amount: Double): String {
    val rounded = amount.roundToInt()
    return if (kotlin.math.abs(amount - rounded) < 0.05) {
        rounded.toString()
    } else {
        val cents = ((amount * 100.0).roundToInt())
        "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
    }
}

object MarketplaceSearchLinks {
    private fun encode(query: String): String =
        URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")

    fun ebayActiveUrl(query: String): String =
        "https://www.ebay.com/sch/i.html?_nkw=${encode(query)}"

    fun ebaySoldUrl(query: String): String =
        "https://www.ebay.com/sch/i.html?_nkw=${encode(query)}&LH_Sold=1&LH_Complete=1"

    fun amazonUrl(query: String): String =
        "https://www.amazon.com/s?k=${encode(query)}"

    fun facebookMarketplaceUrl(query: String): String =
        "https://www.facebook.com/marketplace/search/?query=${encode(query)}"
}

data class AnalyzedItemResult(
    val itemName: String,
    val makerOrBrand: String,
    val category: String,
    val eraOrYear: String,
    val originCountry: String,
    val materials: String,
    val dimensionsOrSpecs: String,
    val identifyingFeatures: String,
    val rarityLevel: String,
    val confidenceNote: String,
    val estimatedValueLow: Double,
    val estimatedValueMid: Double,
    val estimatedValueHigh: Double,
    val searchQuery: String,
    val ebayPriceRange: String,
    val amazonPriceRange: String,
    val fbMarketplacePriceRange: String,
    val suggestedCondition: ItemCondition
)

data class ResellPitchResult(
    val listingTitle: String,
    val listingDescription: String,
    val pricingTip: String
)

@Keep
@IgnoreExtraProperties
data class ThriftFind(
    @DocumentId val id: String = "",
    val userId: String = "",
    val itemName: String = "",
    val makerOrBrand: String = "",
    val category: String = "",
    val eraOrYear: String = "",
    val originCountry: String = "",
    val materials: String = "",
    val dimensionsOrSpecs: String = "",
    val identifyingFeatures: String = "",
    val rarityLevel: String = "Common",
    val confidenceNote: String = "",
    val estimatedValueLow: Double = 0.0,
    val estimatedValueMid: Double = 0.0,
    val estimatedValueHigh: Double = 0.0,
    val searchQuery: String = "",
    val ebayPriceRange: String = "",
    val amazonPriceRange: String = "",
    val fbMarketplacePriceRange: String = "",
    val condition: String = ItemCondition.GOOD.name,
    val resellChannel: String = ResellChannel.EBAY.name,
    val recommendedAskPrice: Double = 0.0,
    val purchaseCost: Double = 0.0,
    val status: String = FindStatus.APPRAISED.name,
    val notes: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun conditionEnum(): ItemCondition = ItemCondition.fromRaw(condition)
    fun channelEnum(): ResellChannel = ResellChannel.fromRaw(resellChannel)
    fun statusEnum(): FindStatus = FindStatus.fromRaw(status)

    fun toCreateMap(ownerUid: String): Map<String, Any> = mapOf(
        "userId" to ownerUid,
        "itemName" to itemName.trim().take(140).ifBlank { "Vintage Find" },
        "makerOrBrand" to makerOrBrand.trim().take(120).ifBlank { "Unmarked Maker" },
        "category" to category.trim().take(60).ifBlank { "Collectibles" },
        "eraOrYear" to eraOrYear.trim().take(80),
        "originCountry" to originCountry.trim().take(80),
        "materials" to materials.trim().take(200),
        "dimensionsOrSpecs" to dimensionsOrSpecs.trim().take(300),
        "identifyingFeatures" to identifyingFeatures.trim().take(500),
        "rarityLevel" to rarityLevel.trim().take(40).ifBlank { "Common" },
        "confidenceNote" to confidenceNote.trim().take(300),
        "estimatedValueLow" to estimatedValueLow.coerceIn(0.0, 1_000_000.0),
        "estimatedValueMid" to estimatedValueMid.coerceIn(0.0, 1_000_000.0),
        "estimatedValueHigh" to estimatedValueHigh.coerceIn(0.0, 1_000_000.0),
        "searchQuery" to searchQuery.trim().take(140).ifBlank { itemName.trim().take(140).ifBlank { "thrift item" } },
        "ebayPriceRange" to ebayPriceRange.trim().take(60),
        "amazonPriceRange" to amazonPriceRange.trim().take(60),
        "fbMarketplacePriceRange" to fbMarketplacePriceRange.trim().take(60),
        "condition" to conditionEnum().name,
        "resellChannel" to channelEnum().name,
        "recommendedAskPrice" to recommendedAskPrice.coerceIn(0.0, 1_000_000.0),
        "purchaseCost" to purchaseCost.coerceIn(0.0, 1_000_000.0),
        "status" to statusEnum().name,
        "notes" to notes.trim().take(500),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    companion object {
        fun fromAnalyzedResult(
            result: AnalyzedItemResult,
            userId: String,
            channel: ResellChannel = ResellChannel.EBAY,
            purchaseCost: Double = 0.0,
            notes: String = ""
        ): ThriftFind {
            val rec = ResellPriceEngine.calculate(
                baseFairMarketValue = result.estimatedValueMid,
                condition = result.suggestedCondition,
                channel = channel,
                purchaseCost = purchaseCost
            )
            return ThriftFind(
                userId = userId,
                itemName = result.itemName,
                makerOrBrand = result.makerOrBrand,
                category = result.category,
                eraOrYear = result.eraOrYear,
                originCountry = result.originCountry,
                materials = result.materials,
                dimensionsOrSpecs = result.dimensionsOrSpecs,
                identifyingFeatures = result.identifyingFeatures,
                rarityLevel = result.rarityLevel,
                confidenceNote = result.confidenceNote,
                estimatedValueLow = result.estimatedValueLow,
                estimatedValueMid = result.estimatedValueMid,
                estimatedValueHigh = result.estimatedValueHigh,
                searchQuery = result.searchQuery,
                ebayPriceRange = result.ebayPriceRange,
                amazonPriceRange = result.amazonPriceRange,
                fbMarketplacePriceRange = result.fbMarketplacePriceRange,
                condition = result.suggestedCondition.name,
                resellChannel = channel.name,
                recommendedAskPrice = rec.listPrice,
                purchaseCost = purchaseCost,
                status = FindStatus.APPRAISED.name,
                notes = notes
            )
        }
    }
}

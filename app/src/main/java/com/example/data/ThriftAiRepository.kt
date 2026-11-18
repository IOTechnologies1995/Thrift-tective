package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.example.model.AnalyzedItemResult
import com.example.model.ItemCondition
import com.example.model.ResellChannel
import com.example.model.ResellPitchResult
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerateContentResponse
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

class ThriftAiRepository {

    private val itemObjectSchema = Schema.obj(
        properties = mapOf(
            "itemName" to Schema.string(description = "Specific name, model, or pattern of the item"),
            "makerOrBrand" to Schema.string(description = "Manufacturer, brand, designer, studio, or artist"),
            "category" to Schema.string(description = "Item category e.g. Vintage Kitchenware, Audio Electronics, Denim Apparel, Ceramic Pottery"),
            "eraOrYear" to Schema.string(description = "Estimated production decade or year range"),
            "originCountry" to Schema.string(description = "Likely country or region of manufacture"),
            "materials" to Schema.string(description = "Primary materials and construction"),
            "dimensionsOrSpecs" to Schema.string(description = "Standard specs, sizing, capacity, or model attributes"),
            "identifyingFeatures" to Schema.string(description = "Key visual hallmarks, stamps, labels, or details visible in the item"),
            "rarityLevel" to Schema.enumeration(
                values = listOf("Common", "Uncommon", "Scarce", "Rare", "Collector Grail"),
                description = "Market scarcity rating"
            ),
            "confidenceNote" to Schema.string(description = "Detective certainty and what bottom stamp/tag/serial to verify"),
            "estimatedValueLow" to Schema.double(description = "Low-end resale value in USD"),
            "estimatedValueMid" to Schema.double(description = "Typical fair market resale value in USD"),
            "estimatedValueHigh" to Schema.double(description = "High-end collector value in USD"),
            "searchQuery" to Schema.string(description = "Concise 3-6 word search query for eBay, Amazon, and Facebook Marketplace"),
            "ebayPriceRange" to Schema.string(description = "Typical eBay sold/listed range e.g. $25 - $48"),
            "amazonPriceRange" to Schema.string(description = "Typical Amazon price range or N/A if vintage-only"),
            "fbMarketplacePriceRange" to Schema.string(description = "Typical Facebook Marketplace local range e.g. $15 - $30"),
            "suggestedCondition" to Schema.enumeration(
                values = listOf("MINT", "EXCELLENT", "GOOD", "FAIR", "PARTS"),
                description = "Estimated visible condition grade"
            )
        )
    )

    private val scanResponseSchema = Schema.obj(
        properties = mapOf(
            "items" to Schema.array(
                items = itemObjectSchema,
                description = "List of 1 or more distinct items identified in the photo"
            )
        )
    )

    private val resellPitchSchema = Schema.obj(
        properties = mapOf(
            "listingTitle" to Schema.string(description = "SEO-friendly resale listing title under 80 characters"),
            "listingDescription" to Schema.string(description = "Concise, honest buyer-ready listing description highlighting maker, specs, and condition"),
            "pricingTip" to Schema.string(description = "Tactical pricing and negotiation advice for this specific selling channel")
        )
    )

    private val scanModelPrimary by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = scanResponseSchema
            }
        )
    }

    private val scanModelFallback by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = scanResponseSchema
            }
        )
    }

    private val pitchModelPrimary by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = resellPitchSchema
            }
        )
    }

    private val pitchModelFallback by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = resellPitchSchema
            }
        )
    }

    private fun isTransientCapacityError(e: Exception): Boolean {
        val msg = (e.message ?: e.localizedMessage ?: "").lowercase()
        return msg.contains("high demand") ||
            msg.contains("503") ||
            msg.contains("unavailable") ||
            msg.contains("overloaded") ||
            msg.contains("temporarily") ||
            msg.contains("resource exhausted") ||
            msg.contains("429")
    }

    private suspend fun executeWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        timeoutMs: Long,
        block: suspend (GenerativeModel) -> GenerateContentResponse
    ): GenerateContentResponse {
        try {
            return withTimeout(timeoutMs) { block(primary) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientCapacityError(e)) throw e
            Log.w(TAG, "Primary model busy (${e.message}); falling back to gemini-3.5-flash-lite")
        }

        delay(1200L)
        try {
            return withTimeout(timeoutMs) { block(fallback) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientCapacityError(e)) throw e
            Log.w(TAG, "Fallback model busy (${e.message}); retrying once")
        }

        delay(1500L)
        return withTimeout(timeoutMs) { block(fallback) }
    }

    suspend fun analyzePhoto(
        bitmap: Bitmap,
        userClues: String,
        detectMultipleItems: Boolean
    ): Result<List<AnalyzedItemResult>> {
        return try {
            val promptText = buildString {
                append("You are Thrift-tective, an expert antique, vintage, and secondhand goods appraiser. ")
                append("Examine the attached photograph carefully. ")
                if (detectMultipleItems) {
                    append("If multiple distinct items are clearly featured, identify each one as a separate entry (up to 5 items). ")
                } else {
                    append("Focus on the primary subject item in the photograph. ")
                }
                if (userClues.isNotBlank()) {
                    append("The user also provided these clues or markings: \"${userClues.trim()}\". ")
                }
                append("Determine what the item is, who made it (brand/manufacturer/maker), era, origin, materials, standard specs, visible hallmarks, ")
                append("estimated low/mid/high USD fair market value, realistic typical price ranges for eBay, Amazon, and Facebook Marketplace, ")
                append("and an optimal searchQuery string for looking up live listings.")
            }

            val response = executeWithFallback(
                primary = scanModelPrimary,
                fallback = scanModelFallback,
                timeoutMs = 55_000L
            ) { model ->
                model.generateContent(
                    content {
                        image(bitmap)
                        text(promptText)
                    }
                )
            }

            val jsonText = response.text ?: throw IllegalStateException("AI appraiser returned an empty response.")
            val parsed = parseAnalyzedItems(jsonText)
            if (parsed.isEmpty()) {
                Result.failure(IllegalStateException("Could not identify any clear item in this photo. Try a closer angle or better lighting."))
            } else {
                Result.success(parsed)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Photo analysis timed out", e)
            Result.failure(IllegalStateException("Analysis timed out. Please check your connection and try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Photo analysis failed", e)
            Result.failure(e)
        }
    }

    suspend fun estimateByDescription(itemDescription: String): Result<AnalyzedItemResult> {
        return try {
            val promptText = buildString {
                append("You are Thrift-tective, an expert secondhand and vintage goods appraiser. ")
                append("Appraise this item from its description: \"${itemDescription.trim()}\". ")
                append("Return 1 item in the items array with realistic maker/brand, standard info, estimated low/mid/high USD value, ")
                append("marketplace price ranges (eBay, Amazon, Facebook Marketplace), and search query.")
            }

            val response = executeWithFallback(
                primary = scanModelPrimary,
                fallback = scanModelFallback,
                timeoutMs = 45_000L
            ) { model ->
                model.generateContent(promptText)
            }

            val jsonText = response.text ?: throw IllegalStateException("AI estimator returned an empty response.")
            val parsed = parseAnalyzedItems(jsonText)
            val first = parsed.firstOrNull()
                ?: throw IllegalStateException("Could not appraise that item description.")
            Result.success(first)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Description valuation timed out", e)
            Result.failure(IllegalStateException("Valuation timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Description valuation failed", e)
            Result.failure(e)
        }
    }

    suspend fun generateResellPitch(
        itemName: String,
        makerOrBrand: String,
        specs: String,
        condition: ItemCondition,
        channel: ResellChannel,
        recommendedPrice: Double
    ): Result<ResellPitchResult> {
        return try {
            val prompt = buildString {
                append("Write a ready-to-post reselling listing and pricing strategy for Thrift-tective.\n")
                append("Item: $itemName\n")
                append("Maker/Brand: $makerOrBrand\n")
                if (specs.isNotBlank()) append("Specs/Details: $specs\n")
                append("Condition: ${condition.label} (${condition.guide})\n")
                append("Selling Channel: ${channel.label} (${channel.strategyNote})\n")
                append("Target Asking Price: $${String.format("%.2f", recommendedPrice)}\n")
                append("Generate a punchy title, honest buyer-friendly description, and tactical negotiation tip tailored to ${channel.label}.")
            }

            val response = executeWithFallback(
                primary = pitchModelPrimary,
                fallback = pitchModelFallback,
                timeoutMs = 45_000L
            ) { model ->
                model.generateContent(prompt)
            }

            val jsonText = response.text ?: throw IllegalStateException("AI listing assistant returned an empty response.")
            val obj = JSONObject(jsonText)
            Result.success(
                ResellPitchResult(
                    listingTitle = obj.optString("listingTitle", itemName).take(100),
                    listingDescription = obj.optString("listingDescription", ""),
                    pricingTip = obj.optString("pricingTip", channel.strategyNote)
                )
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Resell pitch timed out", e)
            Result.failure(IllegalStateException("Listing assistant timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Resell pitch generation failed", e)
            Result.failure(e)
        }
    }

    private fun parseAnalyzedItems(jsonText: String): List<AnalyzedItemResult> {
        val root = JSONObject(jsonText)
        val itemsArray = root.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until itemsArray.length()) {
                val obj = itemsArray.optJSONObject(i) ?: continue
                val low = obj.optDouble("estimatedValueLow", 10.0).coerceAtLeast(0.0)
                val midRaw = obj.optDouble("estimatedValueMid", 20.0).coerceAtLeast(low)
                val high = obj.optDouble("estimatedValueHigh", midRaw).coerceAtLeast(midRaw)
                val name = obj.optString("itemName", "Vintage Item").ifBlank { "Vintage Item" }
                add(
                    AnalyzedItemResult(
                        itemName = name,
                        makerOrBrand = obj.optString("makerOrBrand", "Unknown Maker").ifBlank { "Unknown Maker" },
                        category = obj.optString("category", "Collectibles").ifBlank { "Collectibles" },
                        eraOrYear = obj.optString("eraOrYear", "Unknown Era"),
                        originCountry = obj.optString("originCountry", "Unknown"),
                        materials = obj.optString("materials", "Mixed materials"),
                        dimensionsOrSpecs = obj.optString("dimensionsOrSpecs", "Standard size"),
                        identifyingFeatures = obj.optString("identifyingFeatures", ""),
                        rarityLevel = obj.optString("rarityLevel", "Common"),
                        confidenceNote = obj.optString("confidenceNote", ""),
                        estimatedValueLow = low,
                        estimatedValueMid = midRaw,
                        estimatedValueHigh = high,
                        searchQuery = obj.optString("searchQuery", name).ifBlank { name },
                        ebayPriceRange = obj.optString("ebayPriceRange", "Check live listings"),
                        amazonPriceRange = obj.optString("amazonPriceRange", "Check live listings"),
                        fbMarketplacePriceRange = obj.optString("fbMarketplacePriceRange", "Check local listings"),
                        suggestedCondition = ItemCondition.fromRaw(obj.optString("suggestedCondition", "GOOD"))
                    )
                )
            }
        }
    }

    private companion object {
        const val TAG = "ThriftAiRepo"
    }
}

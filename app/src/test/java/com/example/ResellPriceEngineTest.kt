package com.example

import com.example.model.ItemCondition
import com.example.model.MarketplaceSearchLinks
import com.example.model.ResellChannel
import com.example.model.ResellPriceEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResellPriceEngineTest {

    @Test
    fun conditionOrderingReducesRecommendedAskPriceMonotonically() {
        val baseValue = 100.0
        val mint = ResellPriceEngine.calculate(baseValue, ItemCondition.MINT, ResellChannel.EBAY).listPrice
        val excellent = ResellPriceEngine.calculate(baseValue, ItemCondition.EXCELLENT, ResellChannel.EBAY).listPrice
        val good = ResellPriceEngine.calculate(baseValue, ItemCondition.GOOD, ResellChannel.EBAY).listPrice
        val fair = ResellPriceEngine.calculate(baseValue, ItemCondition.FAIR, ResellChannel.EBAY).listPrice
        val parts = ResellPriceEngine.calculate(baseValue, ItemCondition.PARTS, ResellChannel.EBAY).listPrice

        assertTrue(mint > excellent)
        assertTrue(excellent > good)
        assertTrue(good > fair)
        assertTrue(fair > parts)
    }

    @Test
    fun channelPricingReflectsEbayMarketplaceSecondHandAndYardSaleTiers() {
        val baseValue = 100.0
        val ebay = ResellPriceEngine.calculate(baseValue, ItemCondition.GOOD, ResellChannel.EBAY, purchaseCost = 10.0)
        val marketplace = ResellPriceEngine.calculate(baseValue, ItemCondition.GOOD, ResellChannel.MARKETPLACE, purchaseCost = 10.0)
        val secondHand = ResellPriceEngine.calculate(baseValue, ItemCondition.GOOD, ResellChannel.SECOND_HAND, purchaseCost = 10.0)
        val yardSale = ResellPriceEngine.calculate(baseValue, ItemCondition.GOOD, ResellChannel.YARD_SALE, purchaseCost = 10.0)

        assertTrue(ebay.listPrice > marketplace.listPrice)
        assertTrue(marketplace.listPrice > secondHand.listPrice)
        assertTrue(secondHand.listPrice > yardSale.listPrice)
        assertEquals(0.0, yardSale.estimatedFees, 0.001)
        assertEquals(0.0, marketplace.estimatedFees, 0.001)
        assertTrue(ebay.estimatedFees > 0.0)
    }

    @Test
    fun marketplaceSearchUrlsEncodeQueryProperly() {
        val q = "Pyrex Butterprint 443"
        assertTrue(MarketplaceSearchLinks.ebayActiveUrl(q).contains("ebay.com/sch/i.html?_nkw=Pyrex"))
        assertTrue(MarketplaceSearchLinks.ebaySoldUrl(q).contains("LH_Sold=1"))
        assertTrue(MarketplaceSearchLinks.amazonUrl(q).contains("amazon.com/s?k=Pyrex"))
        assertTrue(MarketplaceSearchLinks.facebookMarketplaceUrl(q).contains("facebook.com/marketplace/search/?query=Pyrex"))
    }
}

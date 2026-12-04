package com.jay.parser.parser

import com.jay.parser.mappers.CustomerMapper
import com.jay.parser.pdf.ParsedPdfFields
import com.jay.parser.pdf.PdfLine
import com.jay.parser.pdf.PdfToken
import kotlin.math.abs

class ImpactWaterLayoutStrategy : BaseLayoutStrategy(), PositionedLayoutStrategy {
    override val name = CUSTOMER_ID

    override fun matches(lines: List<String>): Boolean {
        val markers = lines.map(::compact)
        return markers.any { it.startsWith("IMPACTWATERFOUNDATION") } &&
            markers.any { it.contains("PURCHASEORDER") } &&
            ADDRESS_HEADER in markers && ITEM_HEADER in markers
    }

    override fun score(lines: List<String>): Int = if (matches(lines)) 800 else 0

    override fun parse(lines: List<String>): ParsedPdfFields {
        val clean = nonBlankLines(lines)
        val table = clean.indexOfFirst { compact(it) == ITEM_HEADER }
        val items = if (table < 0) emptyList() else clean.drop(table + 1)
            .takeWhile { !it.startsWith("Total", ignoreCase = true) && !it.equals("Notes", ignoreCase = true) }
            .mapNotNull { line ->
                val row = ITEM_ROW.matchEntire(line) ?: return@mapNotNull null
                val (rawQuantity, sku, rawDescription, rawPrice, rawExtension) = row.destructured
                val quantity = number(rawQuantity) ?: return@mapNotNull null
                val price = number(rawPrice) ?: return@mapNotNull null
                val extension = number(rawExtension) ?: return@mapNotNull null
                if (quantity <= 0 || abs(quantity * price - extension) >= 0.005) return@mapNotNull null
                item(sku.uppercase(), rawDescription.trim().ifBlank { sku }, quantity, price)
            }
        val orderNumber = clean.dropWhile { !compact(it).startsWith("PONUMBERPODATEPAYMENT") }
            .drop(1).firstOrNull()?.let { PO_NUMBER.find(it)?.value?.uppercase() }
        return ParsedPdfFields(
            customerName = CUSTOMER_ID,
            orderNumber = orderNumber,
            terms = CustomerMapper.lookupCustomer(CUSTOMER_ID)?.terms,
            items = items
        )
    }

    override fun parsePositioned(lines: List<PdfLine>): ParsedPdfFields {
        val parsed = parse(lines.map(PdfLine::text))
        val header = lines.indexOfFirst { compact(it.text) == ADDRESS_HEADER }
        if (header < 0) return parsed
        val shipX = lines[header].tokens.sortedBy(PdfToken::x).zipWithNext()
            .lastOrNull { (left, right) -> right.x - left.x - left.width > 20f }
            ?.second?.x ?: return parsed
        val rows = lines.drop(header + 1).takeWhile { compact(it.text) != ITEM_HEADER }
            .map { rebuildText(it.tokens.filter { token -> token.x >= shipX - 1f }) }
            .filter(String::isNotBlank)
        if (rows.size < 4) return parsed
        return parsed.copy(
            shipToCustomer = rows.first(),
            addressLine1 = rows[1],
            addressLine2 = rows.subList(2, rows.size - 2).joinToString(", ").ifBlank { null },
            city = rows[rows.lastIndex - 1],
            state = rows.last()
        )
    }

    private fun rebuildText(tokens: List<PdfToken>): String = buildString {
        var previous: PdfToken? = null
        for (token in tokens.sortedBy(PdfToken::x)) {
            previous?.let { if (token.x - it.x - it.width > 0.8f) append(' ') }
            append(token.text)
            previous = token
        }
    }.trim()

    private fun compact(value: String): String = value.uppercase().replace(Regex("""[^A-Z0-9]"""), "")

    private fun number(value: String): Double? = value.replace(",", "").toDoubleOrNull()

    private companion object {
        const val CUSTOMER_ID = "IMPACT WATER"
        const val ADDRESS_HEADER = "VENDORBILLTOSHIPTO"
        const val ITEM_HEADER = "QTYPARTNUMBERDESCRIPTIONUNITPRICEEXTENSION"
        val PO_NUMBER = Regex("""^IWF-[A-Z0-9]+(?:-[A-Z0-9]+)+\b""", RegexOption.IGNORE_CASE)
        val ITEM_ROW = Regex(
            """^([\d,]+(?:\.\d+)?)\s+([A-Z0-9]+(?:-[A-Z0-9]+)+)\s+(.*?)\$\s*([\d,]+\.\d{2,4})\s+\$\s*([\d,]+\.\d{2})$""",
            RegexOption.IGNORE_CASE
        )
    }
}

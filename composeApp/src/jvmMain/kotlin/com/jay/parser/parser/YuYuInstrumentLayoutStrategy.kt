package com.jay.parser.parser

import com.jay.parser.mappers.CustomerMapper
import com.jay.parser.mappers.ItemMapper
import com.jay.parser.pdf.ParsedPdfFields
import kotlin.math.abs

class YuYuInstrumentLayoutStrategy : BaseLayoutStrategy() {
    override val name = CUSTOMER_ID

    override fun matches(lines: List<String>): Boolean {
        val markers = lines.map(::compact)
        return markers.any { it == "YUYUINSTRUMENTCOMPANY" || it == "YUYUINSTRUMENTCO" } &&
            markers.any { it == "PURCHASEORDER" } &&
            TABLE_HEADER in markers
    }

    override fun score(lines: List<String>): Int = if (matches(lines)) 800 else 0

    override fun parse(lines: List<String>): ParsedPdfFields {
        val clean = nonBlankLines(lines)
        val headerIndex = clean.indexOfFirst { compact(it) == TABLE_HEADER }
        val header = if (headerIndex >= 0) clean.take(headerIndex) else clean
        val address = header.firstNotNullOfOrNull { ADDRESS.matchEntire(it) }
        val items = if (headerIndex < 0) emptyList() else clean.drop(headerIndex + 1)
            .takeWhile { !it.startsWith("TOTAL", ignoreCase = true) }
            .mapNotNull { line ->
                val row = ITEM_ROW.find(line) ?: return@mapNotNull null
                val (sku, rawQuantity, rawPrice, rawAmount) = row.destructured
                val quantity = number(rawQuantity) ?: return@mapNotNull null
                val price = number(rawPrice) ?: return@mapNotNull null
                val amount = number(rawAmount) ?: return@mapNotNull null
                if (quantity <= 0 || abs(quantity * price - amount) >= 0.005) return@mapNotNull null
                item(sku.uppercase(), ItemMapper.getItemDescription(sku).ifBlank { sku }, quantity, price)
            }

        return ParsedPdfFields(
            customerName = CUSTOMER_ID,
            orderNumber = header.firstNotNullOfOrNull { QUOTATION.find(it)?.groupValues?.get(1) },
            shipToCustomer = CUSTOMER_ID.takeIf { address != null },
            addressLine1 = address?.groupValues?.get(1)?.trim(),
            city = address?.groupValues?.get(2)?.trim(),
            state = address?.groupValues?.get(3)?.trim(),
            zip = address?.groupValues?.get(4),
            terms = CustomerMapper.lookupCustomer(CUSTOMER_ID)?.terms,
            items = items
        )
    }

    private fun compact(value: String): String = value.uppercase().replace(Regex("""[^A-Z0-9]"""), "")

    private fun number(value: String): Double? = value.replace(",", "").toDoubleOrNull()

    private companion object {
        const val CUSTOMER_ID = "YU YU INSTRUMENT CO."
        const val TABLE_HEADER = "DESCRIPTIONMODELNOQTYUNITPRICETOTAL"
        val QUOTATION = Regex("""\bQUOTATION\s*:\s*([A-Z0-9][A-Z0-9-]*)""", RegexOption.IGNORE_CASE)
        val ADDRESS = Regex(
            """Address\s*:\s*(.+),\s*([^,]+),\s*(Republic of Korea|South Korea),\s*(\d{5})""",
            RegexOption.IGNORE_CASE
        )
        val ITEM_ROW = Regex(
            """\b([A-Z0-9]+(?:-[A-Z0-9]+)+)\s+([\d,]+(?:\.\d+)?)\s+\$?([\d,]+(?:\.\d+)?)\s+\$?([\d,]+(?:\.\d+)?)$""",
            RegexOption.IGNORE_CASE
        )
    }
}

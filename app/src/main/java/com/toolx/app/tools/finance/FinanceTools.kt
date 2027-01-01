package com.toolx.app.tools.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Discount
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RequestQuote
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.toolx.app.tools.Tool
import com.toolx.app.tools.ToolCategory
import com.toolx.app.tools.ToolModule
import com.toolx.app.tools.ToolScreenFn
import com.toolx.app.ui.common.BigResult
import com.toolx.app.ui.common.Note
import com.toolx.app.ui.common.NumberField
import com.toolx.app.ui.common.OptionChips
import com.toolx.app.ui.common.ResultCard
import com.toolx.app.ui.common.SectionLabel
import com.toolx.app.ui.common.ToggleChip
import com.toolx.app.ui.common.ToolScaffold
import com.toolx.app.ui.common.fmt
import com.toolx.app.ui.common.money
import com.toolx.app.ui.common.parseNum
import kotlin.math.ceil
import kotlin.math.pow

object FinanceTools : ToolModule {

    private fun t(id: String, title: String, desc: String, icon: ImageVector, vararg kw: String) =
        Tool(id, title, desc, icon, ToolCategory.FINANCE, available = true, keywords = kw.toList() + "money")

    override val tools = listOf(
        t("fin_loan", "Loan EMI", "Monthly installment, interest and schedule", Icons.Rounded.RequestQuote, "emi", "mortgage", "installment", "car loan", "interest"),
        t("fin_invest", "Investment", "Lump sum or monthly (SIP) growth", Icons.AutoMirrored.Rounded.TrendingUp, "sip", "compound", "savings", "returns", "interest"),
        t("fin_profit", "Profit calculator", "Monthly and yearly profit from sales or savings", Icons.Rounded.Payments, "earnings", "income", "margin", "markup", "business", "revenue", "sales", "break even", "bank", "deposit", "savings", "interest", "loss", "annual", "per month", "per year"),
        t("fin_bill", "Bill splitter", "Split a bill with tip and tax", Icons.Rounded.Receipt, "tip", "split", "restaurant", "share"),
        t("fin_discount", "Discount", "Sale price after % off and tax", Icons.Rounded.Discount, "sale", "price", "off", "percent"),
    )

    override val screens: Map<String, ToolScreenFn> = mapOf(
        "fin_loan" to { tool, back -> LoanScreen(tool, back) },
        "fin_invest" to { tool, back -> InvestScreen(tool, back) },
        "fin_profit" to { tool, back -> ProfitScreen(tool, back) },
        "fin_bill" to { tool, back -> BillScreen(tool, back) },
        "fin_discount" to { tool, back -> DiscountScreen(tool, back) },
    )
}

// ---------- Formulas (internal so they can be unit-tested) ----------

/** Monthly installment for [principal] at [annualRatePct]% over [months] (reducing balance). */
internal fun emi(principal: Double, annualRatePct: Double, months: Int): Double {
    val r = annualRatePct / 12 / 100
    return if (r == 0.0) principal / months else principal * r * (1 + r).pow(months) / ((1 + r).pow(months) - 1)
}

internal data class YearRow(val year: Int, val principal: Double, val interest: Double, val balance: Double)

/** Year-by-year split of payments into principal and interest. */
internal fun loanSchedule(principal: Double, annualRatePct: Double, months: Int): List<YearRow> {
    val r = annualRatePct / 12 / 100
    val payment = emi(principal, annualRatePct, months)
    var balance = principal
    return (1..ceil(months / 12.0).toInt()).map { year ->
        var p = 0.0; var i = 0.0
        repeat(minOf(12, months - (year - 1) * 12)) {
            val interest = balance * r
            i += interest; p += payment - interest; balance -= payment - interest
        }
        YearRow(year, p, i, balance.coerceAtLeast(0.0))
    }
}

/** Value after [months] of a lump sum plus monthly deposits made at the start of each month, compounded monthly. */
internal fun futureValue(lump: Double, monthly: Double, annualRatePct: Double, months: Int): Double {
    val i = annualRatePct / 12 / 100
    val lumpFv = lump * (1 + i).pow(months)
    val sipFv = if (i == 0.0) monthly * months else monthly * ((1 + i).pow(months) - 1) / i * (1 + i)
    return lumpFv + sipFv
}

// ---------- Loan EMI ----------

@Composable
private fun LoanScreen(tool: Tool, onBack: () -> Unit) {
    var amount by rememberSaveable { mutableStateOf("1000000") }
    var rate by rememberSaveable { mutableStateOf("12") }
    var term by rememberSaveable { mutableStateOf("5") }
    var inYears by rememberSaveable { mutableStateOf(true) }
    val p = parseNum(amount); val annual = parseNum(rate); val t = parseNum(term)

    ToolScaffold(tool.title, onBack) {
        NumberField(amount, { amount = it }, "Loan amount", allowNegative = false)
        NumberField(rate, { rate = it }, "Interest rate (yearly)", suffix = "%", allowNegative = false)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(term, { term = it }, "Term", Modifier.weight(1f), allowNegative = false)
            OptionChips(listOf(true, false), inYears, label = { if (it) "Years" else "Months" }) { inYears = it }
        }
        if (p != null && annual != null && t != null && p > 0 && t > 0) {
            val n = (if (inYears) t * 12 else t).toInt().coerceAtLeast(1)
            val payment = emi(p, annual, n)
            val total = payment * n
            BigResult(money(payment), "Monthly payment (EMI)")
            ResultCard(
                listOf(
                    "Total interest" to money(total - p),
                    "Total payment" to money(total),
                    "Interest share" to "${fmt((total - p) / total * 100, 1)}%",
                    "Number of payments" to n.toString(),
                ),
            )
            SectionLabel("Schedule by year")
            ResultCard(
                loanSchedule(p, annual, n).take(40).map { row ->
                    "Year ${row.year}" to "P ${money(row.principal)} · I ${money(row.interest)} · left ${money(row.balance)}"
                },
            )
            Note("P = principal repaid, I = interest paid in that year.")
        }
    }
}

// ---------- Investment ----------

@Composable
private fun InvestScreen(tool: Tool, onBack: () -> Unit) {
    var initial by rememberSaveable { mutableStateOf("100000") }
    var monthly by rememberSaveable { mutableStateOf("10000") }
    var rate by rememberSaveable { mutableStateOf("10") }
    var years by rememberSaveable { mutableStateOf("10") }
    var inflation by rememberSaveable { mutableStateOf("") }
    val p = parseNum(initial) ?: 0.0; val m = parseNum(monthly) ?: 0.0; val annual = parseNum(rate); val y = parseNum(years)

    ToolScaffold(tool.title, onBack) {
        NumberField(initial, { initial = it }, "Starting amount (lump sum)", allowNegative = false)
        NumberField(monthly, { monthly = it }, "Added every month", allowNegative = false)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(rate, { rate = it }, "Return per year", Modifier.weight(1f), suffix = "%")
            NumberField(years, { years = it }, "Years", Modifier.weight(1f), allowNegative = false)
        }
        NumberField(inflation, { inflation = it }, "Inflation (optional)", suffix = "%", allowNegative = false)
        if (annual != null && y != null && y > 0) {
            val n = (y * 12).toInt()
            fun fv(months: Int) = futureValue(p, m, annual, months)
            val value = fv(n)
            val invested = p + m * n
            BigResult(money(value), "Value after ${fmt(y)} years")
            val rows = mutableListOf(
                "Total invested" to money(invested),
                "Growth" to money(value - invested),
                "Growth multiple" to if (invested > 0) "${fmt(value / invested, 2)}×" else "—",
            )
            parseNum(inflation)?.let { inf -> rows += "In today's money" to money(value / (1 + inf / 100).pow(y)) }
            ResultCard(rows)
            SectionLabel("Growth by year")
            ResultCard((1..y.toInt().coerceAtMost(50)).map { yr -> "Year $yr" to money(fv(yr * 12)) })
            Note("Assumes monthly compounding and deposits at the start of each month. Real returns vary.")
        }
    }
}

// ---------- Bill splitter ----------

@Composable
private fun BillScreen(tool: Tool, onBack: () -> Unit) {
    var bill by rememberSaveable { mutableStateOf("") }
    var tip by rememberSaveable { mutableStateOf("10") }
    var tax by rememberSaveable { mutableStateOf("") }
    var people by rememberSaveable { mutableIntStateOf(2) }
    var roundUp by rememberSaveable { mutableStateOf(false) }
    val b = parseNum(bill)

    ToolScaffold(tool.title, onBack) {
        NumberField(bill, { bill = it }, "Bill amount", allowNegative = false)
        SectionLabel("Tip")
        OptionChips(listOf("0", "5", "10", "15", "18", "20"), tip, label = { "$it%" }) { tip = it }
        NumberField(tip, { tip = it }, "Tip", suffix = "%", allowNegative = false)
        NumberField(tax, { tax = it }, "Tax (optional, if not included)", suffix = "%", allowNegative = false)
        SectionLabel("People")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            FilledTonalIconButton(onClick = { if (people > 1) people-- }) { Icon(Icons.Rounded.Remove, contentDescription = "Fewer people") }
            Text("$people", style = MaterialTheme.typography.headlineSmall)
            FilledTonalIconButton(onClick = { if (people < 100) people++ }) { Icon(Icons.Rounded.Add, contentDescription = "More people") }
        }
        ToggleChip("Round each share up", roundUp) { roundUp = it }
        if (b != null && b > 0) {
            val taxAmt = b * (parseNum(tax) ?: 0.0) / 100
            val tipAmt = b * (parseNum(tip) ?: 0.0) / 100
            val total = b + taxAmt + tipAmt
            val share = total / people
            val shown = if (roundUp) ceil(share) else share
            BigResult(money(shown), "Each person pays")
            ResultCard(
                listOfNotNull(
                    "Tip" to money(tipAmt),
                    taxAmt.takeIf { it > 0 }?.let { "Tax" to money(it) },
                    "Total" to money(total),
                    roundUp.takeIf { it }?.let { "Collected (rounded)" to money(shown * people) },
                ),
            )
        }
    }
}

// ---------- Discount ----------

@Composable
private fun DiscountScreen(tool: Tool, onBack: () -> Unit) {
    var price by rememberSaveable { mutableStateOf("") }
    var off by rememberSaveable { mutableStateOf("20") }
    var extra by rememberSaveable { mutableStateOf("") }
    var tax by rememberSaveable { mutableStateOf("") }
    val p = parseNum(price)

    ToolScaffold(tool.title, onBack) {
        NumberField(price, { price = it }, "Original price", allowNegative = false)
        OptionChips(listOf("10", "15", "20", "25", "30", "40", "50", "70"), off, label = { "$it%" }) { off = it }
        NumberField(off, { off = it }, "Discount", suffix = "%", allowNegative = false)
        NumberField(extra, { extra = it }, "Extra discount on top (optional)", suffix = "%", allowNegative = false)
        NumberField(tax, { tax = it }, "Sales tax (optional)", suffix = "%", allowNegative = false)
        if (p != null && p > 0) {
            val d1 = (parseNum(off) ?: 0.0).coerceIn(0.0, 100.0) / 100
            val d2 = (parseNum(extra) ?: 0.0).coerceIn(0.0, 100.0) / 100
            val afterDiscount = p * (1 - d1) * (1 - d2)
            val taxAmt = afterDiscount * (parseNum(tax) ?: 0.0) / 100
            BigResult(money(afterDiscount + taxAmt), "You pay")
            ResultCard(
                listOfNotNull(
                    "You save" to money(p - afterDiscount),
                    "Effective discount" to "${fmt((1 - (1 - d1) * (1 - d2)) * 100, 2)}%",
                    taxAmt.takeIf { it > 0 }?.let { "Tax" to money(it) },
                ),
            )
            if (d2 > 0) Note("Stacked discounts multiply: ${fmt(d1 * 100)}% then ${fmt(d2 * 100)}% is not ${fmt((d1 + d2) * 100)}%.")
        }
    }
}

// ---------- Profit ----------

/** How often items are sold; [perYear] periods make a year. */
internal enum class SalesPeriod(val label: String, val perYear: Double) {
    DAY("Per day", 365.0), WEEK("Per week", 52.0), MONTH("Per month", 12.0), YEAR("Per year", 1.0)
}

/** A year of business; divide by 12 for a month. [tax] is only charged on a profit. */
internal data class BusinessProfit(val revenue: Double, val itemCosts: Double, val expenses: Double, val tax: Double) {
    val net get() = revenue - itemCosts - expenses - tax
    /** Profit as a share of sales, in %; null without sales. */
    val margin get() = if (revenue > 0) net / revenue * 100 else null
}

internal fun businessProfit(
    price: Double, cost: Double, sold: Double, period: SalesPeriod, monthlyExpenses: Double, taxPct: Double,
): BusinessProfit {
    val items = sold * period.perYear
    val before = (price - cost) * items - monthlyExpenses * 12
    return BusinessProfit(price * items, cost * items, monthlyExpenses * 12, maxOf(0.0, before) * taxPct / 100)
}

/** Items to sell each month to cover the expenses; null if every item loses money. */
internal fun breakEvenItems(price: Double, cost: Double, monthlyExpenses: Double): Double? =
    if (price > cost) ceil(monthlyExpenses / (price - cost) - 1e-9) else null

/** Yearly profit paid out on [amount] at [annualRatePct]%, after [taxPct]% tax on the profit. */
internal fun depositProfit(amount: Double, annualRatePct: Double, taxPct: Double): Double =
    amount * annualRatePct / 100 * (1 - taxPct / 100)

@Composable
private fun ProfitScreen(tool: Tool, onBack: () -> Unit) {
    var savings by rememberSaveable { mutableStateOf(false) }
    ToolScaffold(tool.title, onBack) {
        OptionChips(listOf(false, true), savings, label = { if (it) "Savings or deposit" else "Business" }) { savings = it }
        if (savings) DepositProfit() else BusinessProfitForm()
    }
}

@Composable
private fun BusinessProfitForm() {
    var price by rememberSaveable { mutableStateOf("500") }
    var cost by rememberSaveable { mutableStateOf("300") }
    var sold by rememberSaveable { mutableStateOf("10") }
    var period by rememberSaveable { mutableStateOf(SalesPeriod.DAY) }
    var expenses by rememberSaveable { mutableStateOf("") }
    var tax by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(price, { price = it }, "Selling price", Modifier.weight(1f), allowNegative = false)
        NumberField(cost, { cost = it }, "Cost per item", Modifier.weight(1f), allowNegative = false)
    }
    NumberField(sold, { sold = it }, "Items sold", allowNegative = false)
    OptionChips(SalesPeriod.entries, period, label = { it.label }) { period = it }
    NumberField(expenses, { expenses = it }, "Monthly expenses: rent, salaries… (optional)", allowNegative = false)
    NumberField(tax, { tax = it }, "Tax on profit (optional)", suffix = "%", allowNegative = false)
    Note("Only know your totals? Enter total sales as the price, total cost as the cost, 1 item sold, and the period they cover.")

    val p = parseNum(price); val c = parseNum(cost) ?: 0.0; val n = parseNum(sold)
    if (p == null || n == null) return
    val e = parseNum(expenses) ?: 0.0
    val year = businessProfit(p, c, n, period, e, (parseNum(tax) ?: 0.0).coerceIn(0.0, 100.0))
    fun word(x: Double) = if (x < 0) "loss" else "profit"
    BigResult(money(year.net / 12), "Monthly ${word(year.net)}")
    BigResult(money(year.net), "Yearly ${word(year.net)}")
    fun rows(d: Double) = listOfNotNull(
        "Sales" to money(year.revenue / d),
        "Cost of items" to money(year.itemCosts / d),
        if (e > 0) "Expenses" to money(year.expenses / d) else null,
        if (year.tax > 0) "Tax" to money(year.tax / d) else null,
    )
    ResultCard(rows(12.0), title = "Each month")
    ResultCard(rows(1.0), title = "Each year")
    ResultCard(
        listOfNotNull(
            "Profit per item" to money(p - c),
            year.margin?.let { "Profit margin" to "${fmt(it, 1)}%" },
            if (c > 0) "Markup on cost" to "${fmt((p - c) / c * 100, 1)}%" else null,
            if (e > 0) "Break-even" to (breakEvenItems(p, c, e)?.let { "${fmt(it)} items a month" } ?: "never at this price") else null,
        ),
    )
    if (period == SalesPeriod.DAY) Note("Counts 365 selling days a year. If you close some days, use Per week.")
}

@Composable
private fun DepositProfit() {
    var amount by rememberSaveable { mutableStateOf("100000") }
    var rate by rememberSaveable { mutableStateOf("10") }
    var tax by rememberSaveable { mutableStateOf("") }
    NumberField(amount, { amount = it }, "Amount", allowNegative = false)
    NumberField(rate, { rate = it }, "Profit rate (yearly)", suffix = "%", allowNegative = false)
    NumberField(tax, { tax = it }, "Tax on profit (optional)", suffix = "%", allowNegative = false)
    val a = parseNum(amount); val r = parseNum(rate)
    if (a == null || r == null) return
    val t = (parseNum(tax) ?: 0.0).coerceIn(0.0, 100.0)
    val year = depositProfit(a, r, t)
    BigResult(money(year / 12), "Monthly profit")
    BigResult(money(year), "Yearly profit")
    ResultCard(
        listOfNotNull(
            "Every 3 months" to money(year / 4),
            "Every 6 months" to money(year / 2),
            "Per day" to money(year / 365),
            if (t > 0) "Tax per year" to money(depositProfit(a, r, 0.0) - year) else null,
        ),
    )
    Note("For profit that is paid out to you. If it stays in the account and grows, use the Investment tool.")
}

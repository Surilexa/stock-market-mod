package com.surilexa.stockmarket.market.provider;

import com.google.gson.JsonParser;
import com.surilexa.stockmarket.market.CorporateAction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reads Alpaca's corporate actions, with examples from its API reference. */
class AlpacaActionsTest {
    private static Map<String, CorporateAction> parse(String json) {
        Map<String, CorporateAction> out = new LinkedHashMap<>();
        AlpacaProvider.parseCorporateActions(JsonParser.parseString(json).getAsJsonObject(), out);
        return out;
    }

    @Test
    void readsDividendsAndSplits() {
        Map<String, CorporateAction> got = parse("""
                {"cash_dividends": [{"symbol": "FCF", "rate": 0.125, "special": false, "foreign": false, "ex_date": "2023-05-04",
                   "process_date": "2023-05-19", "payable_date": "2023-05-19", "id": "a", "cusip": "1"}],
                 "forward_splits": [{"symbol": "SRE", "new_rate": 2, "old_rate": 1, "ex_date": "2023-08-22", "process_date": "2023-08-22"}],
                 "reverse_splits": [{"symbol": "MNTS", "new_rate": 1, "old_rate": 50, "ex_date": "2023-08-24", "process_date": "2023-08-24"}],
                 "stock_dividends": [{"symbol": "MSBC", "rate": 1.05, "additional_rate": 0.05, "ex_date": "2023-05-19"}],
                 "name_changes": [{"symbol": "X"}]}
                """);
        assertEquals(4, got.size());
        CorporateAction fcf = got.get("FCF|DIVIDEND|2023-05-04");
        assertEquals(new BigDecimal("0.125"), fcf.rate());
        assertEquals("2-for-1 split", got.get("SRE|SPLIT|2023-08-22").splitName());
        assertEquals("1-for-50 reverse split", got.get("MNTS|SPLIT|2023-08-24").splitName());
        assertEquals("1.05-for-1 split", got.get("MSBC|SPLIT|2023-05-19").splitName());
    }

    @Test
    void skipsWhatItCantUse() {
        assertTrue(parse("""
                {"cash_dividends": [{"symbol": "A", "rate": 1, "special": false, "ex_date": "2023-05-04", "currency": "EUR"},
                   {"symbol": "B", "rate": 1, "special": false}, {"symbol": "C", "rate": 0, "special": false, "ex_date": "2023-05-04"}, 7],
                 "forward_splits": [{"symbol": "D", "new_rate": 2, "old_rate": 0, "ex_date": "2023-08-22"}]}
                """).isEmpty());
    }

    @Test
    void addsUpDifferentPaymentsOnOneDay() {
        String one = "{\"symbol\": \"A\", \"rate\": 1.5, \"special\": false, \"ex_date\": \"2023-05-04\"}";
        String two = "{\"symbol\": \"A\", \"rate\": 0.5, \"special\": false, \"ex_date\": \"2023-05-04\"}";
        assertEquals(0, new BigDecimal("2").compareTo(parse("{\"cash_dividends\": [" + one + "," + two + "]}").values().iterator().next().rate()));
        assertEquals(0, new BigDecimal("1.5").compareTo(parse("{\"cash_dividends\": [" + one + "," + one + "]}").values().iterator().next().rate()));
    }
}

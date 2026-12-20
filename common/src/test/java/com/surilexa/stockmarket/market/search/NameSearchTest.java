package com.surilexa.stockmarket.market.search;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NameSearchTest {
    private static final List<String> NAMES = List.of("Alex", "Big_Steve", "Steve", "Steven2010", "Notch", "xX_Dragon_Xx", "Cameron_99");

    private static void find(String typed, String... expected) {
        assertEquals(List.of(expected), NameSearch.find(NAMES, typed), typed);
    }

    @Test
    void theBestMatchIsFirst() {
        find("steve", "Steve", "Steven2010", "Big_Steve");
        find("STE", "Steve", "Steven2010", "Big_Steve");
        find("otc", "Notch");
        find("drag", "xX_Dragon_Xx");
    }

    @Test
    void typosAreFine() {
        find("setve", "Steve", "Steven2010");
        find("camron", "Cameron_99");
        find("cameron99", "Cameron_99");
        find("nothc", "Notch");
    }

    @Test
    void nothingTypedShowsEveryoneAndNonsenseNobody() {
        assertEquals(NAMES, NameSearch.find(NAMES, "  "));
        find("qqqqqq");
        find("q");
    }
}

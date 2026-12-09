package com.example.sqlite;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StockAlertRulesTest {
    @Test public void initialProductAtOrBelowMinimumAlertsIncludingZeroMinimum() {
        assertTrue(StockAlertRules.shouldAlert(true, 0, 0, 0, 0));
        assertTrue(StockAlertRules.shouldAlert(true, 0, 0, 3, 5));
        assertFalse(StockAlertRules.shouldAlert(true, 0, 0, 6, 5));
    }

    @Test public void alertOccursOnlyWhenCrossingIntoLowState() {
        assertTrue(StockAlertRules.shouldAlert(false, 6, 5, 5, 5));
        assertFalse(StockAlertRules.shouldAlert(false, 5, 5, 3, 5));
        assertFalse(StockAlertRules.shouldAlert(false, 3, 5, 2, 5));
    }

    @Test public void recoveryAndMinimumChangesRearmOrTriggerTheNextCrossing() {
        assertFalse(StockAlertRules.shouldAlert(false, 3, 5, 7, 5));
        assertTrue(StockAlertRules.shouldAlert(false, 7, 5, 5, 5));
        assertTrue(StockAlertRules.shouldAlert(false, 8, 5, 8, 9));
    }
}

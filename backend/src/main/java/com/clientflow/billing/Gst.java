package com.clientflow.billing;

import com.clientflow.web.ApiException;

import java.util.Set;

/**
 * Same state:      CGST (half) + SGST (half).
 * Different state: IGST (full).
 *
 * Example: Rs 10,000 at 18% is Rs 900 + Rs 900 in the same state, or Rs 1,800 IGST across states.
 */
public record Gst(long cgst, long sgst, long igst) {

    private static final Set<Integer> RATES = Set.of(0, 5, 18, 40);

    static void checkRate(int rate) {
        if (!RATES.contains(rate)) throw ApiException.badRequest("GST rate must be 0, 5, 18 or 40");
    }

    public static Gst calculate(long amountPaise, int rate, String agencyState, String clientState) {
        checkRate(rate);
        if (agencyState.equals(clientState)) {
            long half = Math.round(amountPaise * rate / 200.0);
            return new Gst(half, half, 0);
        }
        return new Gst(0, 0, Math.round(amountPaise * rate / 100.0));
    }

    public long total() {
        return cgst + sgst + igst;
    }
}

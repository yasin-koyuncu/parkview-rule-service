package com.parkview.ruleengine.engine;

/**
 * What applies to a parked vehicle now (ADR 0026). The driver app shows one of these; it never works them out itself.
 *
 * <ul>
 *   <li>{@link #PAID}: the stay is charged.</li>
 *   <li>{@link #FREE}: free and without a time limit.</li>
 *   <li>{@link #FREE_TIMED}: free up to a time limit (the "p-skiva" case).</li>
 *   <li>{@link #PERMIT_OK}: a permit is demanded and the plate holds it.</li>
 *   <li>{@link #PERMIT_MISSING}: a permit is demanded and the plate does not hold it.</li>
 *   <li>{@link #PROHIBITED}: parking is not allowed now.</li>
 * </ul>
 */
public enum ParkingMode {
    PAID,
    FREE,
    FREE_TIMED,
    PERMIT_OK,
    PERMIT_MISSING,
    PROHIBITED
}

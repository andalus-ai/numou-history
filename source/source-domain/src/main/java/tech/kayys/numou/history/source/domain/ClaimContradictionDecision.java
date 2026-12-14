package tech.kayys.numou.history.source.domain;

/**
 * Editorial disposition, not a truth score. BOTH_REMAIN_PLAUSIBLE and UNRESOLVED
 * deliberately preserve competing accounts without selecting a winner.
 */
public enum ClaimContradictionDecision {
    ACCEPT_FROM_CLAIM, ACCEPT_TO_CLAIM, BOTH_REMAIN_PLAUSIBLE, UNRESOLVED, WITHDRAW_RELATION
}

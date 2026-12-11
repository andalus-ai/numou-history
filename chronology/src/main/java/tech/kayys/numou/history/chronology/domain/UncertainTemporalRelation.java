package tech.kayys.numou.history.chronology.domain;

/** Relation between two explicitly bounded historical date uncertainties. */
public enum UncertainTemporalRelation {
    DEFINITELY_BEFORE,
    DEFINITELY_AFTER,
    SAME_POSSIBLE_INTERVAL,
    POSSIBLY_OVERLAPS
}

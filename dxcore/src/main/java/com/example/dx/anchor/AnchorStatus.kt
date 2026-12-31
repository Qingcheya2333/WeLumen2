package com.example.dx.anchor

enum class AnchorStatus {

    RESOLVED,

    RESOLVED_DEGRADED,

    AMBIGUOUS,

    MISSING,

    SKIPPED;

    val isHookable: Boolean
        get() = this == RESOLVED || this == RESOLVED_DEGRADED
}

enum class ResolutionTier {
    STATIC,
    TAG_INDEX,
    DEXKIT_SHAPE,
    NONE
}

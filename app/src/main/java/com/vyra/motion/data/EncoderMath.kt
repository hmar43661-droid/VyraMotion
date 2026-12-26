package com.vyra.motion.data

/**
 * The size rules of hardware video encoders, kept free of Android classes so they can be unit-tested.
 *
 * Many phone encoders only accept sizes that are a multiple of 16 (or 2, 4, 8) in width and height. Android then
 * answers "not supported" for a size such as 1920x1080 (1080 is not a multiple of 16) although the same
 * encoder happily encodes 1920x1088, which is that picture with a few extra rows. A project must not be reported
 * as "cannot be exported" in that case.
 */
object EncoderMath {

    /** In order of how good the answer is: nothing, works in steps, works as it is. */
    enum class Kind { NONE, ALIGNED, EXACT }

    /** [kind] EXACT: the size works as it is. ALIGNED: it works at [width] x [height], rounded up to the encoder's steps. */
    data class Support(val kind: Kind, val width: Int, val height: Int)

    fun alignUp(value: Int, step: Int): Int =
        if (step <= 1 || value <= 0) value else ((value + step - 1) / step) * step

    /**
     * Asks [supports] (the encoder's own answer for a size) about the size as given, then turned on its side,
     * then rounded up to the encoder's steps in both orientations. The first yes wins. The answer's width and
     * height are always in the orientation of the project (a portrait project gets a portrait size back even
     * when the encoder only lists the size on its side).
     */
    fun check(width: Int, height: Int, widthStep: Int, heightStep: Int, supports: (Int, Int) -> Boolean): Support {
        if (supports(width, height)) return Support(Kind.EXACT, width, height)
        if (supports(height, width)) return Support(Kind.EXACT, width, height)
        // as given: the steps apply to the project's own width and height
        val alignedW = alignUp(width, widthStep)
        val alignedH = alignUp(height, heightStep)
        if ((alignedW != width || alignedH != height) && supports(alignedW, alignedH)) {
            return Support(Kind.ALIGNED, alignedW, alignedH)
        }
        // on its side: the encoder lists the other orientation, so its steps apply the other way round
        val sideW = alignUp(height, widthStep)
        val sideH = alignUp(width, heightStep)
        if ((sideW != height || sideH != width) && supports(sideW, sideH)) {
            return Support(Kind.ALIGNED, alignUp(width, heightStep), alignUp(height, widthStep))
        }
        return Support(Kind.NONE, width, height)
    }

    /** The better of two answers: exact beats aligned beats none. */
    fun better(a: Support, b: Support): Support = if (b.kind.ordinal > a.kind.ordinal) b else a
}

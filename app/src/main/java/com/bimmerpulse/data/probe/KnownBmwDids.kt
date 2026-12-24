package com.bimmerpulse.data.probe

/** BMW DIDs documented by the OBDb project (see the header of the resource file for source and license). */
object KnownBmwDids {
    private const val RESOURCE = "/bmw_known_dids.txt"

    /** In scan order: transmission (18) and chassis (29) first. Lines are "<ECU> <DID> <label>"; '#' starts a comment. */
    fun load(): List<DidRequest> =
        checkNotNull(KnownBmwDids::class.java.getResourceAsStream(RESOURCE)) { "$RESOURCE is missing" }
            .bufferedReader()
            .useLines { lines ->
                lines.filter { it.isNotBlank() && !it.startsWith("#") }
                    .map { line -> line.split(' ', limit = 3).let { (ecu, did, label) -> DidRequest(ecu, did, label) } }
                    .toList()
            }
}

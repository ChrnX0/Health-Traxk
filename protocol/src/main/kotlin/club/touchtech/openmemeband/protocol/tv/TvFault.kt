package club.touchtech.openmemeband.protocol.tv

import java.io.IOException

/** Why a TV could not be paired with or used. */
public enum class TvFault {
    /** Nothing answers there: the TV is unplugged, on another network, or its address changed. */
    AWAY,

    /** The TV is there and refuses this phone: it was reset, or never paired. */
    UNKNOWN_PHONE,

    /** What answers at the address is not the TV that was paired. */
    ANOTHER_TV,

    /** The code typed is not the one on the TV. */
    WRONG_CODE,

    /** The TV took its code off the screen before the right one was typed. */
    CODE_GONE,

    /** The TV answered, but not in a way this app knows. */
    NOT_UNDERSTOOD,
}

public class TvException(public val fault: TvFault, message: String, cause: Throwable? = null) : IOException(message, cause)

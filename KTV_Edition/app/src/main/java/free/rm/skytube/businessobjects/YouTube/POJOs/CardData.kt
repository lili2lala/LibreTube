/*
 * SkyTube KTV Edition
 * Based on SkyTube, GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.POJOs

import java.io.Serializable

/**
 * Base metadata model for searchable YouTube items.
 */
open class CardData : Serializable {
    var id: String? = null
    var title: String? = null
    var description: String? = null
    var publishTimestamp: Long? = null
    var publishTimestampExact: Boolean = false
    var thumbnailUrl: String? = null

    override fun toString(): String {
        return "${javaClass.simpleName}{id='$id', title='$title'}"
    }
}

package com.mantz_it.rfanalyzer.source

/**
 * <h1>RF Analyzer - Converter Offset Source</h1>
 *
 * Module:      ConverterOffsetSource.kt
 * Description: A source that can receive through an external frequency converter (an
 *              upconverter like the Ham It Up, the LNB of a satellite dish): the Source tab's
 *              Frequency Offset. The app sees the frequencies in front of the converter.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
interface ConverterOffsetSource : IQSourceInterface {
    /**
     * Added to the device's frequencies: [frequency], [minFrequency], [maxFrequency] and the
     * samples' are the device's plus this. A change only relabels them, the device stays tuned
     * where it is. Set it before [frequency] (which includes it): the device is tuned to
     * [frequency] minus the offset.
     */
    var frequencyOffset: Long
}

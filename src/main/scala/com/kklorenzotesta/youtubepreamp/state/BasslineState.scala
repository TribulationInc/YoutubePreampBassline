package com.kklorenzotesta.youtubepreamp.state

/** V1 bassline settings. Defaults keep the original YoutubePreamp sound intact.
  * Old stored PreampState JSON is compatible through Circe's withDefaults.
  */
case class BasslineState(
    enabled: Boolean = false,
    compressorEnabled: Boolean = true,
    mode: String = "mosfet",
    subInput: Int = 100,
    cleanLevel: Int = 100,
    drive: Int = 35,
    highPass: Int = 95,
    lowPass: Int = 180,
    attack: Int = 35,
    sustain: Int = 55,
    compression: Int = 35,
    wetLevel: Int = 45,
)

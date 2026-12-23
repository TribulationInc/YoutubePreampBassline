package com.kklorenzotesta.youtubepreamp.dom

import scala.scalajs.js
import scala.math.Pi
import scala.math.cos
import scala.math.log10
import scala.math.sin
import scala.scalajs.js.typedarray.Float32Array

import com.kklorenzotesta.youtubepreamp.audio.preamp.Preamp
import com.kklorenzotesta.youtubepreamp.state.BasslineState
import com.kklorenzotesta.youtubepreamp.state.PersistentState
import org.scalajs.dom.raw.Element
import org.scalajs.dom.raw.Event
import org.scalajs.dom.raw.HTMLInputElement
import org.scalajs.dom.raw.HTMLElement
import org.scalajs.dom.window
import scalatags.JsDom.all._
import scalatags.JsDom.tags2.output
import scalatags.JsDom.tags2.section

/** Hardware-inspired bassline panel, mounted within the original YoutubePreamp. */
private[dom] object BasslineInjector {

  def apply()(implicit preamp: Preamp, state: PersistentState): DomInjector =
    (initialize, panel)

  private def persist(f: BasslineState => BasslineState)(implicit state: PersistentState): Unit =
    state.update(s => s.copy(basslineState = f(s.basslineState)))

  private def fader(
      title: String,
      name: String,
      minValue: Int,
      maxValue: Int,
      initial: Int,
      units: String = "",
  )(onValue: Int => Unit)(save: (BasslineState, Int) => BasslineState)(implicit
      state: PersistentState,
  ) = section(cls := "bassline-fader")(
    label(attr("for") := s"bassline-$name")(title),
    input(
      id := s"bassline-$name",
      `type` := "range",
      min := minValue,
      max := maxValue,
      value := initial,
      oninput := { e: Event =>
        val target = e.target.asInstanceOf[HTMLInputElement]
        val current = target.valueAsNumber.toInt
        onValue(current)
        target.parentElement.querySelector("output").textContent = s"$current$units"
        persist(s => save(s, current))
      },
    ),
    output(s"$initial$units"),
  )

  private def lever(
      title: String,
      name: String,
      onLabel: String,
      offLabel: String,
      initial: Boolean,
  )(onValue: Boolean => Unit)(save: (BasslineState, Boolean) => BasslineState)(implicit
      state: PersistentState,
  ) = section(cls := "bassline-switch-unit")(
    span(cls := "bassline-control-caption")(title),
    label(cls := "bassline-lever", attr("for") := s"bassline-$name")(
      input(
        List(
          id := s"bassline-$name",
          `type` := "checkbox",
          onchange := { e: Event =>
            val enabled = e.target.asInstanceOf[HTMLInputElement].checked
            onValue(enabled)
            persist(s => save(s, enabled))
          },
        ) ++ (if (initial) List(checked) else Nil),
      ),
      span(cls := "bassline-lever-track")(span(cls := "bassline-lever-handle")),
    ),
    div(cls := "bassline-switch-labels")(
      span(offLabel),
      span(onLabel),
    ),
  )

  private def driveControl(initial: Int)(implicit
      preamp: Preamp,
      state: PersistentState,
  ) = section(cls := "bassline-drive")(
    span(cls := "bassline-control-caption")("DRIVE"),
    div(cls := "bassline-drive-shell")(
      div(cls := "bassline-rotary-face")(
        span(cls := "bassline-rotary-indicator"),
      ),
      input(
        id := "bassline-drive",
        `type` := "range",
        min := 0,
        max := 100,
        value := initial,
        attr("aria-label") := "Drive (0–100)",
        oninput := { e: Event =>
          val target = e.target.asInstanceOf[HTMLInputElement]
          val value = target.valueAsNumber.toInt
          preamp.xOver.bassline.setDrive(value)
          val face = target.parentElement.querySelector(".bassline-rotary-face")
            .asInstanceOf[HTMLElement]
          face.style.transform = s"rotate(${-130 + value * 2.6}deg)"
          target.parentElement.parentElement.querySelector("output").textContent =
            value.toString
          persist(_.copy(drive = value))
        },
      ),
    ),
    output(initial.toString),
  )

  private def panel(implicit preamp: Preamp, state: PersistentState) = {
    val s = state.initialState.basslineState
    val dsp = preamp.xOver.bassline
    section(id := "bassline")(
      header(cls := "bassline-heading")(
        div(
          span(cls := "bassline-name")("BASSLINE"),
          small("HARMONIC GENERATOR / OPTICAL DYNAMICS"),
        ),
        span(cls := "bassline-revision")("01 ///"),
      ),
      div(id := "bassline-meter", cls := "bassline-meter", attr("role") := "img",
        attr("aria-label") := "Two needles: clean plus harmonics in ivory, distorted branch in red"),
      div(cls := "bassline-legend")(
        span(cls := "bassline-legend-clean")("BASS MIX"),
        span(cls := "bassline-legend-wet")("HARMONICS"),
        span(cls := "bassline-dsp-state", id := "bassline-status")("DSP LOADING"),
      ),
      div(cls := "bassline-top-controls")(
        lever("HARMONICS", "enabled", "ON", "OFF", s.enabled)(dsp.setEnabled)(
          (current, value) => current.copy(enabled = value),
        ),
        lever("CLIPPING", "mode", "GE", "MOS", s.mode == "germanium")(
          value => dsp.setMode(if (value) "germanium" else "mosfet"),
        )((current, value) => current.copy(mode = if (value) "germanium" else "mosfet")),
        lever("OPTICAL COMP", "comp-enabled", "ON", "OFF", s.compressorEnabled)(
          dsp.setCompressorEnabled,
        )((current, value) => current.copy(compressorEnabled = value)),
      ),
      div(cls := "bassline-controls")(
        div(cls := "bassline-control-group")(
          span(cls := "bassline-group-label")("INPUT / COLOUR"),
          div(cls := "bassline-control-row")(
            fader("SUB INPUT", "sub-input", 0, 200, s.subInput, "%")(
              dsp.setSubInput,
            )((current, value) => current.copy(subInput = value)),
            driveControl(s.drive),
            fader("CLEAN", "clean", 0, 150, s.cleanLevel, "%")(
              dsp.setCleanLevel,
            )((current, value) => current.copy(cleanLevel = value)),
          ),
        ),
        div(cls := "bassline-control-group")(
          span(cls := "bassline-group-label")("4TH ORDER BESSEL / 24 dB PER OCT"),
          div(cls := "bassline-control-row")(
            fader("HIGH PASS", "hp", 95, 200, s.highPass, " Hz")(
              dsp.setHighPass,
            )((current, value) => current.copy(highPass = value)),
            fader("LOW PASS", "lp", 150, 400, s.lowPass, " Hz")(
              dsp.setLowPass,
            )((current, value) => current.copy(lowPass = value)),
          ),
        ),
        div(cls := "bassline-control-group")(
          span(cls := "bassline-group-label")("LDR / OP-AMP COMPRESSOR"),
          div(cls := "bassline-control-row")(
            fader("ATTACK", "attack", 0, 100, s.attack)(
              dsp.setAttack,
            )((current, value) => current.copy(attack = value)),
            fader("SUSTAIN", "sustain", 0, 100, s.sustain)(
              dsp.setSustain,
            )((current, value) => current.copy(sustain = value)),
            fader("COMPRESSION", "compression", 0, 100, s.compression)(
              dsp.setCompression,
            )((current, value) => current.copy(compression = value)),
            fader("DIST LEVEL", "wet", 0, 100, s.wetLevel, "%")(
              dsp.setWetLevel,
            )((current, value) => current.copy(wetLevel = value)),
          ),
        ),
      ),
      footer(cls := "bassline-footer")(
        span("CLEAN SUB + PROCESSED HARMONICS"),
        span("BAKELITE SERIES"),
      ),
    )
  }

  // The panel state is restored independently from browser storage; this also
  // avoids depending on initial HTML checkbox change events to load the DSP.
  private def initialize(root: Element)(implicit
      preamp: Preamp,
      state: PersistentState,
  ): Unit = {
    val saved = state.initialState.basslineState
    val dsp = preamp.xOver.bassline
    dsp.setSubInput(saved.subInput)
    dsp.setCleanLevel(saved.cleanLevel)
    dsp.setDrive(saved.drive)
    dsp.setMode(saved.mode)
    dsp.setHighPass(saved.highPass)
    dsp.setLowPass(saved.lowPass)
    dsp.setAttack(saved.attack)
    dsp.setSustain(saved.sustain)
    dsp.setCompression(saved.compression)
    dsp.setCompressorEnabled(saved.compressorEnabled)
    dsp.setWetLevel(saved.wetLevel)
    dsp.setEnabled(saved.enabled)
    val face = root.querySelector(".bassline-rotary-face").asInstanceOf[HTMLElement]
    face.style.transform = s"rotate(${-130 + saved.drive * 2.6}deg)"
    val meter = root.querySelector("#bassline-meter")
    meter.innerHTML = meterMarkup
    val mixNeedle = meter.querySelector("#bassline-mix-needle")
    val wetNeedle = meter.querySelector("#bassline-wet-needle")
    val status = root.querySelector("#bassline-status")
    val mixSamples = new Float32Array(1024)
    val wetSamples = new Float32Array(1024)
    var currentMix = 0.0
    var currentWet = 0.0

    def rms(analyser: org.scalajs.dom.raw.AnalyserNode, array: Float32Array): Double = {
      analyser.asInstanceOf[js.Dynamic].getFloatTimeDomainData(array)
      var sum = 0.0
      var i = 0
      while (i < array.length) {
        val v = array(i).toDouble
        sum += v * v
        i += 1
      }
      math.sqrt(sum / array.length)
    }
    def position(level: Double): (Double, Double) = {
      val angle = (-58.0 + level * 116.0) * Pi / 180.0
      (300 + 154 * sin(angle), 220 - 154 * cos(angle))
    }
    def setNeedle(needle: Element, level: Double): Unit = {
      val (x, y) = position(level)
      needle.setAttribute("x2", x.toString)
      needle.setAttribute("y2", y.toString)
    }
    def scaledLevel(analyser: org.scalajs.dom.raw.AnalyserNode, samples: Float32Array): Double = {
      val db = 20 * log10(math.max(0.00001, rms(analyser, samples)))
      math.max(0.0, math.min(1.0, (db + 48.0) / 51.0))
    }
    def draw(): Unit = {
      val targetMix = scaledLevel(dsp.getMixAnalyser, mixSamples)
      val targetWet = scaledLevel(dsp.getWetAnalyser, wetSamples)
      currentMix += (targetMix - currentMix) * (if (targetMix > currentMix) 0.20 else 0.08)
      currentWet += (targetWet - currentWet) * (if (targetWet > currentWet) 0.20 else 0.08)
      setNeedle(mixNeedle, currentMix)
      setNeedle(wetNeedle, currentWet)
      val stateText = dsp.getLoadStatus match {
        case "ready"  => "DSP ONLINE"
        case "failed" => "DSP UNAVAILABLE · CLEAN ONLY"
        case _        => "DSP LOADING · CLEAN ONLY"
      }
      if (status.textContent != stateText) status.textContent = stateText
      if (root.asInstanceOf[js.Dynamic].isConnected.asInstanceOf[Boolean]) window.requestAnimationFrame((_: Double) => draw())
    }
    window.requestAnimationFrame((_: Double) => draw())
  }

  private def meterMarkup: String = {
    val ticks = (0 to 10).map { i =>
      val angle = (-58.0 + i * 11.6) * Pi / 180
      val inner = 168.0
      val outer = if (i % 2 == 0) 194.0 else 183.0
      val x1 = 300 + inner * sin(angle)
      val y1 = 220 - inner * cos(angle)
      val x2 = 300 + outer * sin(angle)
      val y2 = 220 - outer * cos(angle)
      val tickColour = if (i > 7) "#b45d50" else "#769886"
      s"""<line x1="$x1" y1="$y1" x2="$x2" y2="$y2" stroke="$tickColour" stroke-width="2"/>"""
    }.mkString
    val labels = List("-40", "-30", "-20", "-10", "-5", "0").zipWithIndex.map {
      case (value, index) =>
        val angle = (-58.0 + index * 23.2) * Pi / 180
        val x = 300 + 151 * sin(angle)
        val y = 220 - 151 * cos(angle)
        s"""<text x="$x" y="$y" text-anchor="middle" font-size="14" fill="#445448">$value</text>"""
    }.mkString
    s"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 600 246" role="presentation">
      <rect width="600" height="246" rx="7" fill="#dfddca"/>
      <path d="M 128 92 Q 300 -15 472 92" fill="none" stroke="#8fa895" stroke-width="15" opacity="0.75"/>
      <path d="M 445 70 Q 460 81 473 95" fill="none" stroke="#c48472" stroke-width="15" opacity="0.8"/>
      $ticks $labels
      <text x="300" y="26" text-anchor="middle" font-size="19" letter-spacing="5" fill="#829987" font-weight="bold">BASSLINE VU</text>
      <text x="300" y="185" text-anchor="middle" font-size="12" letter-spacing="2" fill="#555648">HARMONIC GENERATOR</text>
      <line id="bassline-mix-needle" x1="300" y1="220" x2="170" y2="136" stroke="#404637" stroke-width="4.6"/>
      <line id="bassline-wet-needle" x1="300" y1="220" x2="170" y2="136" stroke="#b94d45" stroke-width="2.8"/>
      <circle cx="300" cy="220" r="10" fill="#36372d" stroke="#8b8a75" stroke-width="3"/>
      </svg>"""
  }
}

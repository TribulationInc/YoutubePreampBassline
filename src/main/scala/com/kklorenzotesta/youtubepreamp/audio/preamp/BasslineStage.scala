package com.kklorenzotesta.youtubepreamp.audio.preamp

import scala.concurrent.ExecutionContext.Implicits.global
import scala.util.Failure
import scala.util.Success
import scala.scalajs.js

import com.kklorenzotesta.youtubepreamp.audio.AudioStage
import com.kklorenzotesta.youtubepreamp.audio.AudioStage.AudioStageBuilder
import com.kklorenzotesta.youtubepreamp.native.chrome.Runtime
import org.scalajs.dom.console
import org.scalajs.dom.raw.AnalyserNode
import org.scalajs.dom.raw.AudioContext
import org.scalajs.dom.raw.AudioNode
import org.scalajs.dom.raw.GainNode

/** Parallel SUB clean / harmonics processing stage.
  *
  * The clean path goes straight to the sum. The wet path goes through an
  * independently adjustable SUB INPUT gain, then an AudioWorklet which models
  * the op-amp, nonlinear clipping, fourth-order Bessel high/low pass and an
  * LDR-inspired optical compressor. The wet level is mixed back AFTER all DSP.
  *
  * Startup is fail-closed: only clean audio plays until the extension-packaged
  * AudioWorklet module has loaded. Other crossover bands stay unaffected.
  */
class BasslineStage private (output: AudioStage)(implicit
    val context: AudioContext,
) extends AudioStage {
  override val inputNode: GainNode = context.createGain()

  private val cleanGain = context.createGain()
  private val subInputGain = context.createGain()
  private val wetGain = context.createGain()
  private val summingNode = context.createGain()
  private val wetAnalyser = context.createAnalyser()
  private val mixAnalyser = context.createAnalyser()

  inputNode.gain.value = 1
  cleanGain.gain.value = 1
  subInputGain.gain.value = 1
  wetGain.gain.value = 0
  summingNode.gain.value = 1
  wetAnalyser.fftSize = 1024
  mixAnalyser.fftSize = 1024

  inputNode.connect(cleanGain)
  cleanGain.connect(summingNode)
  inputNode.connect(subInputGain)
  wetGain.connect(wetAnalyser)
  wetAnalyser.connect(summingNode)
  summingNode.connect(mixAnalyser)
  mixAnalyser.connect(output.inputNode)

  private var enabled: Boolean = false
  private var wetLevel: Double = 0.45
  private var processor: Option[js.Dynamic] = None
  private var loadStatus: String = "loading"

  private var drive: Int = 35
  private var mode: String = "mosfet"
  private var highPass: Int = 95
  private var lowPass: Int = 180
  private var attack: Int = 35
  private var sustain: Int = 55
  private var compression: Int = 35
  private var compressorEnabled: Boolean = true

  /** Actual samples are available only when connected to the graph. */
  def getMixAnalyser: AnalyserNode = mixAnalyser
  def getWetAnalyser: AnalyserNode = wetAnalyser
  def getLoadStatus: String = loadStatus

  private def ramp(node: GainNode, target: Double): Unit = {
    node.gain.setTargetAtTime(target, context.currentTime, 0.012)
  }

  /** V1 gain labels use a percentage of linear input/output amplitude. */
  def setSubInput(value: Int): Unit = ramp(subInputGain, value.max(0).min(200) / 100.0)
  def setCleanLevel(value: Int): Unit = ramp(cleanGain, value.max(0).min(150) / 100.0)
  def setWetLevel(value: Int): Unit = {
    wetLevel = value.max(0).min(100) / 100.0
    updateWetConnection()
  }
  def setEnabled(value: Boolean): Unit = {
    enabled = value
    updateWetConnection()
  }

  private def updateWetConnection(): Unit =
    ramp(wetGain, if (enabled && processor.nonEmpty) wetLevel else 0)

  def setDrive(value: Int): Unit = { drive = value; pushParameters() }
  def setMode(value: String): Unit = {
    mode = if (value == "germanium") "germanium" else "mosfet"
    pushParameters()
  }
  def setHighPass(value: Int): Unit = { highPass = value; pushParameters() }
  def setLowPass(value: Int): Unit = { lowPass = value; pushParameters() }
  def setAttack(value: Int): Unit = { attack = value; pushParameters() }
  def setSustain(value: Int): Unit = { sustain = value; pushParameters() }
  def setCompression(value: Int): Unit = { compression = value; pushParameters() }
  def setCompressorEnabled(value: Boolean): Unit = {
    compressorEnabled = value
    pushParameters()
  }

  private def pushParameters(): Unit = processor.foreach { node =>
    node.port.postMessage(
      js.Dynamic.literal(
        "type" -> "configure",
        "params" -> js.Dynamic.literal(
          "drive" -> drive,
          "mode" -> mode,
          "hp" -> highPass,
          "lp" -> lowPass,
          "attack" -> attack,
          "sustain" -> sustain,
          "compression" -> compression,
          "compressorEnabled" -> compressorEnabled,
        ),
      ),
    )
  }

  private def initializeProcessor(): Unit = {
    // AudioWorklet may be missing entirely, causing a synchronous exception
    // before addModule returns. In every failure path SUB CLEAN survives.
    try {
      val moduleUrl = Runtime.getURL("js/bassline-processor.js")
      val promise = context
        .asInstanceOf[js.Dynamic]
        .audioWorklet
        .addModule(moduleUrl)
        .asInstanceOf[js.Promise[Unit]]
      promise.toFuture.onComplete {
        case Success(_) =>
          try {
            val node = js.Dynamic.newInstance(js.Dynamic.global.AudioWorkletNode)(
              context,
              "youtube-bassline-v1",
              js.Dynamic.literal("outputChannelCount" -> js.Array(2)),
            )
            subInputGain.connect(node.asInstanceOf[AudioNode])
            node.asInstanceOf[AudioNode].connect(wetGain)
            processor = Some(node)
            pushParameters()
            loadStatus = "ready"
            updateWetConnection()
          } catch {
            case error: Throwable =>
              loadStatus = "failed"
              console.error("Bassline processor creation failed", error.getMessage)
          }
        case Failure(error) =>
          loadStatus = "failed"
          console.error("Bassline AudioWorklet failed to load", error.getMessage)
      }
    } catch {
      case error: Throwable =>
        loadStatus = "failed"
        console.error("Bassline AudioWorklet unavailable", error.getMessage)
    }
  }

  initializeProcessor()
}

object BasslineStage {
  def apply()(implicit
      context: AudioContext,
  ): AudioStageBuilder[BasslineStage, AudioStage] = new BasslineStage(_)
}

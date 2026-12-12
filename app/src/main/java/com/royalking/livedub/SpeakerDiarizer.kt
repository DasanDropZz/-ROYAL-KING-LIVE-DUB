
package com.royalking.livedub

import android.content.Context
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig

data class SpeakerSegment(
    val start: Float,
    val end: Float,
    val speakerId: Int,
    val confidence: Float
)

class SpeakerDiarizer(context: Context) {

    private val diarizer: OfflineSpeakerDiarization

    init {
        val config = OfflineSpeakerDiarizationConfig(
            segmentation = OfflineSpeakerSegmentationModelConfig(
                pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(
                    model = "segmentation.onnx",
                    windowShiftRatio = 0.1f
                ),
                numThreads = 2,
                debug = false,
                provider = "cpu"
            ),
            embedding = SpeakerEmbeddingExtractorConfig(
                model = "embedding.onnx",
                numThreads = 2,
                debug = false,
                provider = "cpu"
            ),
            clustering = FastClusteringConfig(
                numClusters = -1,
                threshold = 0.5f,
                computeConfidence = true
            ),
            minDurationOn = 0.2f,
            minDurationOff = 0.5f
        )

        diarizer = OfflineSpeakerDiarization(
            assetManager = context.assets,
            config = config
        )
    }

    fun sampleRate(): Int {
        return diarizer.sampleRate()
    }

    fun detect(samples: FloatArray): List<SpeakerSegment> {
        return diarizer.process(samples).map {
            SpeakerSegment(
                start = it.start,
                end = it.end,
                speakerId = it.speaker,
                confidence = it.confidence
            )
        }
    }

    fun close() {
        diarizer.release()
    }
}

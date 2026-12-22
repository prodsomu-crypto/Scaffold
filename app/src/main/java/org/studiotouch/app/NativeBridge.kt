package org.studiotouch.app

object NativeBridge {
    external fun initialise(projectPath: String): Boolean
    external fun play()
    external fun stop()
    external fun setTempo(bpm: Int)
    external fun addTrack(trackName: String): Int
    external fun addAudioTrack(trackName: String): Int
    external fun importAudioFile(sourcePath: String, trackIndex: Int): Boolean
    external fun addEffect(trackIndex: Int, effectName: String): Boolean
    external fun addPattern(trackIndex: Int, startBar: Int): Int
    external fun selectPattern(trackIndex: Int, patternIndex: Int)
    external fun toggleNote(trackIndex: Int, pitch: Int, startBeat: Double)
    external fun listNotes(trackIndex: Int, patternIndex: Int): String
    external fun setTrackVolume(trackIndex: Int, db: Float)
    external fun trackName(trackIndex: Int): String
    external fun trackCount(): Int
    external fun getTempo(): Int
    external fun trackVolumeDb(trackIndex: Int): Float
    external fun trackClipBars(trackIndex: Int): String
    external fun trackIsMidi(trackIndex: Int): Boolean
    external fun trackHasAudioClip(trackIndex: Int): Boolean
    external fun previewNote(trackIndex: Int, pitch: Int, velocity: Int): Boolean
    external fun releasePreviewNote(trackIndex: Int, pitch: Int)
    external fun record(trackIndex: Int): Boolean
    external fun save()
}

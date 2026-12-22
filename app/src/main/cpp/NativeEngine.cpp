#include <jni.h>
#include <memory>
#include <mutex>
#include <vector>
#include <cmath>
#include <sstream>
#include <tracktion_engine/tracktion_engine.h>

namespace te = tracktion;

namespace
{
std::mutex engineMutex;
std::unique_ptr<juce::ScopedJuceInitialiser_GUI> juceInitialiser;
std::unique_ptr<te::Engine> engine;
std::unique_ptr<te::Edit> edit;
std::vector<std::vector<te::MidiClip*>> clipsByTrack;
std::vector<te::MidiClip*> activeClips;
const te::MPESourceID previewMidiSource = te::createUniqueMPESourceID();
juce::File editFile;

juce::String fromJava(JNIEnv* env, jstring value)
{
    if (value == nullptr)
        return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    juce::String result = juce::String::fromUTF8(chars != nullptr ? chars : "");
    if (chars != nullptr)
        env->ReleaseStringUTFChars(value, chars);
    return result;
}

te::MidiClip* makeMidiClip(te::AudioTrack& track, double startBeat, double lengthBeats)
{
    const auto start = te::BeatPosition::fromBeats(startBeat);
    const auto length = te::BeatDuration::fromBeats(lengthBeats);
    const auto range = edit->tempoSequence.toTime({ start, length });
    auto clip = track.insertMIDIClip("Pattern", range, nullptr);
    return clip.get();
}

void addSynth(te::AudioTrack& track)
{
    auto plugin = edit->getPluginCache().createNewPlugin(te::FourOscPlugin::xmlTypeName, {});
    if (plugin != nullptr)
        track.pluginList.insertPlugin(*plugin, 0, nullptr);
}

void rebuildClipIndex()
{
    clipsByTrack.clear();
    activeClips.clear();
    auto tracks = te::getAudioTracks(*edit);
    for (auto* track : tracks)
    {
        std::vector<te::MidiClip*> found;
        for (auto* item : track->getClips())
            if (auto* midi = dynamic_cast<te::MidiClip*>(item))
                found.push_back(midi);

        clipsByTrack.push_back(found);
        activeClips.push_back(found.empty() ? nullptr : found.front());
    }
}

 
void enableWaveInputs()
{
    auto& dm = engine->getDeviceManager();

    for (int i = 0; i < dm.getNumWaveInDevices(); ++i)
        if (auto* input = dm.getWaveInDevice(i))
            input->setChannelConfiguration(te::ChannelConfiguration::mono());

    for (int i = 0; i < dm.getNumWaveInDevices(); ++i)
    {
        if (auto* input = dm.getWaveInDevice(i))
        {
            input->setMonitorMode(te::InputDevice::MonitorMode::automatic);
            input->setEnabled(true);
        }
    }
}

void createStarterProject()
{
    edit->ensureNumberOfAudioTracks(4);
    auto tracks = te::getAudioTracks(*edit);
    const juce::String names[] = { "Lead", "Bass", "Drums", "Pad" };
    const juce::Colour colours[] = {
        juce::Colour(0xff71c8ba), juce::Colour(0xffa88be8),
        juce::Colour(0xffe4a45c), juce::Colour(0xff76a7e8)
    };

    for (int i = 0; i < 4; ++i)
    {
        tracks[i]->setName(names[i]);
        tracks[i]->setColour(colours[i]);
        addSynth(*tracks[i]);
        makeMidiClip(*tracks[i], 0.0, 16.0);
    }

    rebuildClipIndex();

    auto& lead = activeClips[0]->getSequence();
    lead.addNote(72, te::BeatPosition::fromBeats(0), te::BeatDuration::fromBeats(1), 112, 0, nullptr);
    lead.addNote(74, te::BeatPosition::fromBeats(2), te::BeatDuration::fromBeats(1), 105, 0, nullptr);
    lead.addNote(76, te::BeatPosition::fromBeats(4), te::BeatDuration::fromBeats(2), 115, 0, nullptr);
    lead.addNote(79, te::BeatPosition::fromBeats(8), te::BeatDuration::fromBeats(1), 110, 0, nullptr);
    lead.addNote(76, te::BeatPosition::fromBeats(10), te::BeatDuration::fromBeats(2), 108, 0, nullptr);

    auto& bass = activeClips[1]->getSequence();
    for (double beat : { 0.0, 4.0, 8.0, 12.0 })
        bass.addNote(36, te::BeatPosition::fromBeats(beat), te::BeatDuration::fromBeats(1.5), 112, 0, nullptr);

    auto& drums = activeClips[2]->getSequence();
    for (double beat : { 0.0, 2.0, 4.0, 6.0, 8.0, 10.0, 12.0, 14.0 })
        drums.addNote(48, te::BeatPosition::fromBeats(beat), te::BeatDuration::fromBeats(0.25), 100, 0, nullptr);

    auto& pad = activeClips[3]->getSequence();
    pad.addNote(60, te::BeatPosition::fromBeats(0), te::BeatDuration::fromBeats(8), 80, 0, nullptr);
    pad.addNote(64, te::BeatPosition::fromBeats(0), te::BeatDuration::fromBeats(8), 80, 0, nullptr);
    pad.addNote(67, te::BeatPosition::fromBeats(0), te::BeatDuration::fromBeats(8), 80, 0, nullptr);

    edit->tempoSequence.getTempo(0)->setBpm(100.0);
    te::EditFileOperations(*edit).save(true, true, false);
}
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_org_studiotouch_app_NativeBridge_initialise(JNIEnv* env, jobject, jstring projectPath)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    try
    {
        if (engine != nullptr && edit != nullptr)
            return JNI_TRUE;

        if (juceInitialiser == nullptr)
            juceInitialiser = std::make_unique<juce::ScopedJuceInitialiser_GUI>();

        engine = std::make_unique<te::Engine>("Aurora DAW");
        const auto folder = juce::File(fromJava(env, projectPath));
        folder.createDirectory();
        editFile = folder.getChildFile("AuroraProject.tracktionedit");

        if (editFile.existsAsFile())
            edit = te::loadEditFromFile(*engine, editFile);
        else
            edit = te::createEmptyEdit(*engine, editFile);

        if (edit == nullptr)
            return JNI_FALSE;

        edit->editFileRetriever = [] { return editFile; };
        edit->playInStopEnabled = true;
        if (te::getAudioTracks(*edit).isEmpty())
            createStarterProject();
        else
            rebuildClipIndex();

        edit->getTransport().ensureContextAllocated();
        return JNI_TRUE;
    }
    catch (...)
    {
        edit.reset();
        engine.reset();
        return JNI_FALSE;
    }
}

extern "C"
JNIEXPORT void JNICALL
Java_org_studiotouch_app_NativeBridge_play(JNIEnv*, jobject)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr)
        return;
    auto& transport = edit->getTransport();
    transport.ensureContextAllocated();
    if (transport.isPlaying())
        transport.stop(false, false);
    else
        transport.playFromStart(true);
}

extern "C"
JNIEXPORT void JNICALL
Java_org_studiotouch_app_NativeBridge_stop(JNIEnv*, jobject)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit != nullptr)
        edit->getTransport().stop(false, false);
}

extern "C"
JNIEXPORT void JNICALL
Java_org_studiotouch_app_NativeBridge_setTempo(JNIEnv*, jobject, jint bpm)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit != nullptr)
        if (auto* tempo = edit->tempoSequence.getTempo(0))
            tempo->setBpm(juce::jlimit(40.0, 240.0, (double)bpm));
}

extern "C"
JNIEXPORT jint JNICALL
Java_org_studiotouch_app_NativeBridge_addTrack(JNIEnv* env, jobject, jstring trackName)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr)
        return -1;
    auto tracks = te::getAudioTracks(*edit);
    edit->ensureNumberOfAudioTracks(tracks.size() + 1);
    tracks = te::getAudioTracks(*edit);
    auto* track = tracks.getLast();
    track->setName(fromJava(env, trackName));
    addSynth(*track);
    auto* clip = makeMidiClip(*track, 0.0, 16.0);
    clipsByTrack.push_back({ clip });
    activeClips.push_back(clip);
    te::EditFileOperations(*edit).save(true, true, false);
    return tracks.size() - 1;
}


extern "C"
JNIEXPORT jint JNICALL
Java_org_studiotouch_app_NativeBridge_addAudioTrack(JNIEnv* env, jobject, jstring trackName)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr)
        return -1;

    auto tracks = te::getAudioTracks(*edit);
    edit->ensureNumberOfAudioTracks(tracks.size() + 1);
    tracks = te::getAudioTracks(*edit);

    auto* track = tracks.getLast();
    track->setName(fromJava(env, trackName));
    track->setColour(juce::Colour(0xffd29a68));

    clipsByTrack.emplace_back();
    activeClips.push_back(nullptr);
    edit->restartPlayback();
    te::EditFileOperations(*edit).save(true, true, false);
    return tracks.size() - 1;
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_org_studiotouch_app_NativeBridge_importAudioFile(JNIEnv* env, jobject,
                                                       jstring sourcePath, jint trackIndex)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr)
        return JNI_FALSE;

    auto tracks = te::getAudioTracks(*edit);
    if (trackIndex < 0 || trackIndex >= tracks.size())
        return JNI_FALSE;

    const auto file = juce::File(fromJava(env, sourcePath));
    if (!file.existsAsFile())
        return JNI_FALSE;

    te::AudioFile audioFile(*engine, file);
    if (!audioFile.isValid())
        return JNI_FALSE;

    auto* track = tracks[trackIndex];
    const auto clipPosition = te::ClipPosition{
        { {}, te::TimeDuration::fromSeconds(audioFile.getLength()) }, {}
    };
    auto clip = track->insertWaveClip(file.getFileNameWithoutExtension(), file,
                                      clipPosition, false);
    if (clip == nullptr)
        return JNI_FALSE;

    edit->restartPlayback();
    te::EditFileOperations(*edit).save(true, true, false);
    return JNI_TRUE;
}

extern "C"
JNIEXPORT jint JNICALL
Java_org_studiotouch_app_NativeBridge_addPattern(JNIEnv*, jobject, jint trackIndex, jint startBar)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr || trackIndex < 0 || trackIndex >= (jint)clipsByTrack.size())
        return -1;
    auto tracks = te::getAudioTracks(*edit);
    if (trackIndex >= tracks.size())
        return -1;
    auto* clip = makeMidiClip(*tracks[trackIndex], (double)startBar * 4.0, 16.0);
    if (clip == nullptr)
        return -1;
    clipsByTrack[trackIndex].push_back(clip);
    activeClips[trackIndex] = clip;
    te::EditFileOperations(*edit).save(true, true, false);
    return (jint)clipsByTrack[trackIndex].size() - 1;
}

extern "C"
JNIEXPORT void JNICALL
Java_org_studiotouch_app_NativeBridge_selectPattern(JNIEnv*, jobject, jint trackIndex, jint patternIndex)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (trackIndex >= 0 && trackIndex < (jint)clipsByTrack.size()
        && patternIndex >= 0 && patternIndex < (jint)clipsByTrack[trackIndex].size())
        activeClips[trackIndex] = clipsByTrack[trackIndex][patternIndex];
}

extern "C"
JNIEXPORT void JNICALL
Java_org_studiotouch_app_NativeBridge_toggleNote(JNIEnv*, jobject, jint trackIndex, jint pitch, jdouble startBeat)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (trackIndex < 0 || trackIndex >= (jint)activeClips.size() || activeClips[trackIndex] == nullptr)
        return;
    auto& sequence = activeClips[trackIndex]->getSequence();
    const auto start = te::BeatPosition::fromBeats(startBeat);
    for (auto* note : sequence.getNotes())
    {
        if (note->getNoteNumber() == pitch && std::abs(note->getStartBeat().inBeats() - startBeat) < 0.001)
        {
            sequence.removeNote(*note, nullptr);
            return;
        }
    }
    sequence.addNote(pitch, start, te::BeatDuration::fromBeats(1.0), 105, 0, nullptr);
}

 
extern "C"
JNIEXPORT jboolean JNICALL
Java_org_studiotouch_app_NativeBridge_addEffect(JNIEnv* env, jobject,
                                                 jint trackIndex, jstring effectName)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr)
        return JNI_FALSE;

    auto tracks = te::getAudioTracks(*edit);
    if (trackIndex < 0 || trackIndex >= tracks.size())
        return JNI_FALSE;

    const auto name = fromJava(env, effectName).toLowerCase();
    juce::String typeName;

    if (name == "equaliser")      typeName = te::EqualiserPlugin::xmlTypeName;
    else if (name == "compressor") typeName = te::CompressorPlugin::xmlTypeName;
    else if (name == "reverb")     typeName = te::ReverbPlugin::xmlTypeName;
    else if (name == "delay")      typeName = te::DelayPlugin::xmlTypeName;
    else if (name == "chorus")     typeName = te::ChorusPlugin::xmlTypeName;
    else
        return JNI_FALSE;

    auto plugin = edit->getPluginCache().createNewPlugin(typeName, {});
    if (plugin == nullptr)
        return JNI_FALSE;

    auto* track = tracks[trackIndex];
    int insertIndex = track->pluginList.indexOf(track->getVolumePlugin());
    if (insertIndex < 0)
        insertIndex = track->pluginList.getPlugins().size();

    track->pluginList.insertPlugin(*plugin, insertIndex, nullptr);
    edit->restartPlayback();
    te::EditFileOperations(*edit).save(true, true, false);
    return JNI_TRUE;
}

extern "C"
JNIEXPORT void JNICALL
Java_org_studiotouch_app_NativeBridge_setTrackVolume(JNIEnv*, jobject, jint trackIndex, jfloat db)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr)
        return;
    auto tracks = te::getAudioTracks(*edit);
    if (trackIndex >= 0 && trackIndex < tracks.size())
        tracks[trackIndex]->getVolumePlugin()->setVolumeDb(juce::jlimit(-60.0f, 6.0f, (float)db));
}

extern "C"
JNIEXPORT jstring JNICALL
Java_org_studiotouch_app_NativeBridge_trackName(JNIEnv* env, jobject, jint trackIndex)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr)
        return env->NewStringUTF("");
    auto tracks = te::getAudioTracks(*edit);
    if (trackIndex < 0 || trackIndex >= tracks.size())
        return env->NewStringUTF("");
    const auto name = tracks[trackIndex]->getName().toStdString();
    return env->NewStringUTF(name.c_str());
}

extern "C"
JNIEXPORT jint JNICALL
Java_org_studiotouch_app_NativeBridge_trackCount(JNIEnv*, jobject)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    return edit != nullptr ? te::getAudioTracks(*edit).size() : 0;
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_org_studiotouch_app_NativeBridge_record(JNIEnv*, jobject, jint trackIndex)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr)
        return JNI_FALSE;

    auto& transport = edit->getTransport();
    if (transport.isRecording())
    {
        transport.stop(true, false);
        te::EditFileOperations(*edit).save(true, true, false);
        return JNI_FALSE;
    }

    enableWaveInputs();
    transport.ensureContextAllocated();

    auto tracks = te::getAudioTracks(*edit);
    if (trackIndex < 0 || trackIndex >= tracks.size())
        return JNI_FALSE;

    bool hasInput = false;
    for (auto instance : edit->getAllInputDevices())
    {
        if (instance->getInputDevice().getDeviceType() == te::InputDevice::waveDevice)
        {
            [[maybe_unused]] auto result = instance->setTarget(
                tracks[trackIndex]->itemID, true, &edit->getUndoManager(), 0);
            instance->setRecordingEnabled(tracks[trackIndex]->itemID, true);
            hasInput = true;
        }
    }

    if (!hasInput)
        return JNI_FALSE;

    edit->restartPlayback();
    transport.record(false);
    return transport.isRecording() ? JNI_TRUE : JNI_FALSE;
}


extern "C"
JNIEXPORT jboolean JNICALL
Java_org_studiotouch_app_NativeBridge_previewNote(JNIEnv*, jobject, jint trackIndex, jint pitch, jint velocity)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr || pitch < 0 || pitch > 127)
        return JNI_FALSE;

    auto tracks = te::getAudioTracks(*edit);
    if (trackIndex < 0 || trackIndex >= tracks.size()
        || trackIndex >= (jint)clipsByTrack.size()
        || clipsByTrack[trackIndex].empty())
        return JNI_FALSE;

    edit->getTransport().ensureContextAllocated();
    tracks[trackIndex]->injectLiveMidiMessage(
        juce::MidiMessage::noteOn(1, pitch, (juce::uint8)juce::jlimit(1, 127, velocity)),
        previewMidiSource);
    return JNI_TRUE;
}

extern "C"
JNIEXPORT void JNICALL
Java_org_studiotouch_app_NativeBridge_releasePreviewNote(JNIEnv*, jobject, jint trackIndex, jint pitch)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr || pitch < 0 || pitch > 127)
        return;

    auto tracks = te::getAudioTracks(*edit);
    if (trackIndex < 0 || trackIndex >= tracks.size()
        || trackIndex >= (jint)clipsByTrack.size()
        || clipsByTrack[trackIndex].empty())
        return;

    tracks[trackIndex]->injectLiveMidiMessage(
        juce::MidiMessage::noteOff(1, pitch),
        previewMidiSource);
}


extern "C"
JNIEXPORT jint JNICALL
Java_org_studiotouch_app_NativeBridge_getTempo(JNIEnv*, jobject)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr)
        return 100;
    if (auto* tempo = edit->tempoSequence.getTempo(0))
        return (jint)std::lround(tempo->getBpm());
    return 100;
}

extern "C"
JNIEXPORT jfloat JNICALL
Java_org_studiotouch_app_NativeBridge_trackVolumeDb(JNIEnv*, jobject, jint trackIndex)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr)
        return 0.0f;
    auto tracks = te::getAudioTracks(*edit);
    if (trackIndex < 0 || trackIndex >= tracks.size())
        return 0.0f;
    if (auto* volume = tracks[trackIndex]->getVolumePlugin())
        return volume->getVolumeDb();
    return 0.0f;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_org_studiotouch_app_NativeBridge_trackClipBars(JNIEnv* env, jobject, jint trackIndex)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr)
        return env->NewStringUTF("");

    auto tracks = te::getAudioTracks(*edit);
    if (trackIndex < 0 || trackIndex >= tracks.size())
        return env->NewStringUTF("");

    std::ostringstream output;
    bool first = true;
    if (trackIndex < (jint)clipsByTrack.size() && !clipsByTrack[trackIndex].empty())
    {
        for (auto* clip : clipsByTrack[trackIndex])
        {
            if (clip == nullptr)
                continue;
            if (!first) output << ";";
            output << (int)std::lround(clip->getStartBeat().inBeats() / 4.0);
            first = false;
        }
    }
    else
    {
        for (auto* item : tracks[trackIndex]->getClips())
        {
            if (dynamic_cast<te::WaveAudioClip*> (item) == nullptr)
                continue;
            if (!first) output << ";";
            output << (int)std::lround(item->getStartBeat().inBeats() / 4.0);
            first = false;
        }
    }
    return env->NewStringUTF(output.str().c_str());
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_org_studiotouch_app_NativeBridge_trackIsMidi(JNIEnv*, jobject, jint trackIndex)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    return trackIndex >= 0 && trackIndex < (jint)clipsByTrack.size()
        && !clipsByTrack[trackIndex].empty() ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_org_studiotouch_app_NativeBridge_trackHasAudioClip(JNIEnv*, jobject, jint trackIndex)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit == nullptr)
        return JNI_FALSE;
    auto tracks = te::getAudioTracks(*edit);
    if (trackIndex < 0 || trackIndex >= tracks.size())
        return JNI_FALSE;
    for (auto* item : tracks[trackIndex]->getClips())
        if (dynamic_cast<te::WaveAudioClip*>(item) != nullptr)
            return JNI_TRUE;
    return JNI_FALSE;
}

extern "C"
JNIEXPORT void JNICALL
Java_org_studiotouch_app_NativeBridge_save(JNIEnv*, jobject)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (edit != nullptr)
        te::EditFileOperations(*edit).save(true, true, false);
}

extern "C"
JNIEXPORT jstring JNICALL
Java_org_studiotouch_app_NativeBridge_listNotes(JNIEnv* env, jobject, jint trackIndex, jint patternIndex)
{
    std::lock_guard<std::mutex> lock(engineMutex);
    if (trackIndex < 0 || trackIndex >= (jint)clipsByTrack.size()
        || patternIndex < 0 || patternIndex >= (jint)clipsByTrack[trackIndex].size())
        return env->NewStringUTF("");
    auto* clip = clipsByTrack[trackIndex][patternIndex];
    if (clip == nullptr)
        return env->NewStringUTF("");

    std::ostringstream output;
    const auto& sequence = clip->getSequence();
    for (auto* note : sequence.getNotes())
        output << note->getNoteNumber() << ","
               << (int)std::lround(note->getStartBeat().inBeats()) << ";";
    return env->NewStringUTF(output.str().c_str());
}

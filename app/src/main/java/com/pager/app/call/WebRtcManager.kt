package com.pager.app.call

import android.content.Context
import android.util.Log
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription

class WebRtcManager(private val context: Context) {

    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var audioTrack: AudioTrack? = null
    private var eglBase: EglBase? = null

    var onConnected: (() -> Unit)? = null
    var onDisconnected: (() -> Unit)? = null
    var onLocalSdp: ((SessionDescription) -> Unit)? = null
    var onIceCandidate: ((IceCandidate) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    private val iceServers = listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer()
    )

    fun initialize() {
        try {
            eglBase = EglBase.create()

            PeerConnectionFactory.InitializationOptions.builder(context)
                .createInitializationOptions()
                .let { PeerConnectionFactory.initialize(it) }

            val options = PeerConnectionFactory.Options()
            peerConnectionFactory = PeerConnectionFactory.builder()
                .setOptions(options)
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase!!.eglBaseContext))
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase!!.eglBaseContext, true, true))
                .createPeerConnectionFactory()

            Log.i("WebRtcManager", "PeerConnectionFactory инициализирован")
        } catch (e: Exception) {
            Log.e("WebRtcManager", "Ошибка инициализации", e)
            onError?.invoke("Ошибка инициализации WebRTC: ${e.message}")
        }
    }

    fun createPeerConnection() {
        val factory = peerConnectionFactory ?: return
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }

        peerConnection = factory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {
                Log.d("WebRtcManager", "Signaling: $state")
            }

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                Log.i("WebRtcManager", "ICE connection: $state")
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        onConnected?.invoke()
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED,
                    PeerConnection.IceConnectionState.FAILED,
                    PeerConnection.IceConnectionState.CLOSED -> {
                        onDisconnected?.invoke()
                    }
                    else -> {}
                }
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) {
                Log.d("WebRtcManager", "ICE receiving: $receiving")
            }

            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
                Log.d("WebRtcManager", "ICE gathering: $state")
            }

            override fun onIceCandidate(candidate: IceCandidate?) {
                candidate?.let {
                    Log.d("WebRtcManager", "ICE candidate: ${it.sdp}")
                    onIceCandidate?.invoke(it)
                }
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {
                Log.d("WebRtcManager", "ICE candidates removed")
            }

            override fun onAddStream(stream: MediaStream?) {
                Log.i("WebRtcManager", "Remote stream added: ${stream?.id}")
            }

            override fun onRemoveStream(stream: MediaStream?) {
                Log.d("WebRtcManager", "Remote stream removed")
            }

            override fun onDataChannel(channel: DataChannel?) {
                Log.d("WebRtcManager", "Data channel: ${channel?.label()}")
            }

            override fun onRenegotiationNeeded() {
                Log.d("WebRtcManager", "Renegotiation needed")
            }

            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                Log.d("WebRtcManager", "Remote track added")
            }
        })

        createAudioSource()
        Log.i("WebRtcManager", "PeerConnection создан")
    }

    private fun createAudioSource() {
        val factory = peerConnectionFactory ?: return
        val pc = peerConnection ?: return

        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googTypingNoiseDetection", "true"))
        }

        val audioSource = factory.createAudioSource(constraints)
        audioTrack = factory.createAudioTrack("audio_track", audioSource)
        audioTrack?.setEnabled(true)

        pc.addTrack(audioTrack)
        Log.i("WebRtcManager", "Audio track добавлен")
    }

    fun createOffer() {
        val pc = peerConnection ?: run {
            onError?.invoke("PeerConnection не создан")
            return
        }

        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
        }

        pc.createOffer(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                sdp?.let {
                    Log.i("WebRtcManager", "Offer создан: ${it.type}")
                    pc.setLocalDescription(object : SdpObserver {
                        override fun onSetSuccess() {
                            Log.d("WebRtcManager", "Local description установлен")
                        }
                        override fun onSetFailure(error: String?) {
                            Log.e("WebRtcManager", "Set local description failed: $error")
                        }
                        override fun onCreateSuccess(sdp: SessionDescription?) {}
                        override fun onCreateFailure(error: String?) {}
                    }, it)
                    onLocalSdp?.invoke(it)
                }
            }

            override fun onSetSuccess() {}

            override fun onCreateFailure(error: String?) {
                Log.e("WebRtcManager", "Offer failed: $error")
                onError?.invoke("Создание offer failed: $error")
            }

            override fun onSetFailure(error: String?) {
                Log.e("WebRtcManager", "Set local description failed: $error")
            }
        }, constraints)
    }

    fun createAnswer() {
        val pc = peerConnection ?: run {
            onError?.invoke("PeerConnection не создан")
            return
        }

        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
        }

        pc.createAnswer(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                sdp?.let {
                    Log.i("WebRtcManager", "Answer создан: ${it.type}")
                    pc.setLocalDescription(object : SdpObserver {
                        override fun onSetSuccess() {
                            Log.d("WebRtcManager", "Local description установлен")
                        }
                        override fun onSetFailure(error: String?) {
                            Log.e("WebRtcManager", "Set local description failed: $error")
                        }
                        override fun onCreateSuccess(sdp: SessionDescription?) {}
                        override fun onCreateFailure(error: String?) {}
                    }, it)
                    onLocalSdp?.invoke(it)
                }
            }

            override fun onSetSuccess() {}

            override fun onCreateFailure(error: String?) {
                Log.e("WebRtcManager", "Answer failed: $error")
                onError?.invoke("Создание answer failed: $error")
            }

            override fun onSetFailure(error: String?) {
                Log.e("WebRtcManager", "Set local description failed: $error")
            }
        }, constraints)
    }

    fun setRemoteDescription(sdp: SessionDescription) {
        val pc = peerConnection ?: return

        pc.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                Log.i("WebRtcManager", "Remote SDP установлен: ${sdp.type}")
            }

            override fun onSetFailure(error: String?) {
                Log.e("WebRtcManager", "Set remote SDP failed: $error")
                onError?.invoke("Установка remote SDP failed: $error")
            }

            override fun onCreateSuccess(sdp: SessionDescription?) {}
            override fun onCreateFailure(error: String?) {}
        }, sdp)
    }

    fun addIceCandidate(candidate: IceCandidate) {
        peerConnection?.addIceCandidate(candidate)
        Log.d("WebRtcManager", "ICE candidate добавлен")
    }

    fun setSpeakerMode(enabled: Boolean) {
        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            audioManager.mode = if (enabled) {
                android.media.AudioManager.MODE_IN_COMMUNICATION
            } else {
                android.media.AudioManager.MODE_NORMAL
            }
            audioManager.isSpeakerphoneOn = enabled
            Log.i("WebRtcManager", "Speaker mode: $enabled")
        } catch (e: Exception) {
            Log.e("WebRtcManager", "Ошибка установки speaker mode", e)
        }
    }

    fun dispose() {
        try {
            audioTrack?.dispose()
            audioTrack = null
            peerConnection?.close()
            peerConnection?.dispose()
            peerConnection = null
            peerConnectionFactory?.dispose()
            peerConnectionFactory = null
            eglBase?.release()
            eglBase = null
            Log.i("WebRtcManager", "Ресурсы освобождены")
        } catch (e: Exception) {
            Log.e("WebRtcManager", "Ошибка освобождения ресурсов", e)
        }
    }
}

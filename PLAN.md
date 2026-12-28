# Everpal Test: spec

One APK that tests a Xiaomi evergo/everpal phone (MT6833, Mali-G57, 4/6 GB RAM, 1080x2400 90 Hz) on custom ROMs,
Android 12-17. The tester taps Start, answers prompts, and sends one zip.

## Rules
- Plain Java, no Gradle, no libraries, no Kotlin. `build.sh`: aapt2 + javac + d8 + NDK clang (arm64-v8a, x86_64) + zipalign + apksigner
  (debug keystore; create it if missing). SDK `~/Android/Sdk` (platform android-36, build-tools 36.0.0, NDK 28.2). minSdk 31, target 35.
  Native libs are 16 KB aligned (`-Wl,-z,max-page-size=16384`), stored uncompressed. `-lvulkan -landroid`.
- `build.sh` also runs `check/CalcCheck.java` with `java -ea` and fails if it fails. Output: `../builds/app/EverpalTest-1.0.apk`.
- Short, clear English on screen. Never report PASS for something that was not measured or confirmed. Thresholds that are guesses are WARN, not FAIL.
- Every step is independent: a crash, hang or exception in one must not stop the others.

## Done already
AndroidManifest.xml, jni/native.c (Vulkan compute + swapchain, RAM pattern, memory hog), jni/hash.inc, N.java, Calc.java, check/CalcCheck.java (passes),
assets/{avc.mp4,hevc.mp4,vp9.webm,av1.mp4}: 1920x1080, 90 frames, quadrants TL red, TR green, BL blue, BR grey, white square moving across y=500.

## Runner (Main.java, single activity)
- Step list on the home screen: title, PASS/FAIL/WARN/INFO/SKIP, detail. "Start all", "Send report", tap a row to run one step.
  Two switches, off by default: "Include root logs" and on by default: "Open heavy websites".
- The home screen says what the zip contains: device info, results, a few seconds of test audio from the mic, logs. No photos.
- Steps run on their own thread. Automatic steps have a timeout: FAIL "no answer after N s". Steps that wait for a person have none.
- `ask(question)` with Yes/No/Skip, `prompt(text, button)`, `show(view)`. Back = skip this step. Stage is full screen; home handles edge-to-edge insets.
- The current step id is saved with commit() before it runs. If the app starts and finds one, the app died in it: record FAIL with
  ActivityManager.getHistoricalProcessExitReasons (reason, description, memory; save the trace stream), then offer Continue.
- Report zip: report.txt, results.json, getprop, own logcat, exit traces, echo WAVs, and with root: dmesg, logcat -b all, dumpsys SurfaceFlinger,
  meminfo, sensorservice, media.audio_flinger, /proc/swaps, zram mm_stat, tombstone list + newest, getenforce. Save it in Downloads through
  MediaStore and share that uri. Each root command has a 20 s timeout. No su = say so and continue.

## Steps, in this order
1. info: model, ROM fingerprint, kernel, GPU driver, RAM, swap total/free. WARN if no swap.
2. cpu: cores present vs usable, load all cores 8 s, top frequency per core vs its max, thermal status.
3. ram: N.ram(). 4. storage: write 256 MB + fsync, read back, compare; MB/s.
5. battery: level, voltage, current, temperature. FAIL on impossible values.
6. sensors: list all; run each continuous sensor 2 s; rate, mean, noise. FAIL if a continuous sensor sends nothing.
7. gyro still (phone on table): rate, drift, |g| 9.3-10.3. 8. gyro moving: "tilt slowly every way for 10 s" incl. steering-wheel, Calc.gyroFit: axis map, sign, delay, scale.
   Ask again if an axis moved less than 0.3 rad/s rms. FAIL if a different axis map fits clearly better; WARN on delay > 40 ms or scale off > 10 %.
9. proximity near and far; light changes when covered.
10. gles: offscreen ES3 draw read back against CPU values, texture, MSAA resolve. 11. gpu load: heavy shader 10 s on screen, fps, ask.
12. bgmi colour: SurfaceView, setFixedSize(720,1600), EGL config R8G8B8A0, preferring EGL_BUFFER_SIZE 24, GLES3, photo-like pattern; log EGL_NATIVE_VISUAL_ID.
    Ask "clean picture, no blocks/grain/wrong colours?". Tell them a screenshot will not show this bug. On-screen composition only, so no automatic PASS.
13. vulkan: N.vulkan(surface). 14. ui: many animated views + RenderEffect blur 8 s, FrameMetrics, late frames %.
15. video decode: each asset with each hardware decoder (and default if none), ByteBuffer mode, COLOR_FormatYUV420Flexible, getOutputImage, frame count and quadrant colours.
16. video encode: AVC and HEVC hardware encoders through an input surface, mux, then the same decode check. 17. video on screen: SurfaceView and TextureView at once, ask.
18. display colours, 19. refresh rate: highest mode, Choreographer, measured within 5 %. 20. touch grid, 21. multi-touch 5 fingers.
22. speaker + mic loop: 1 kHz tone, Calc.tone, MIC and CAMCORDER. 23. earpiece, ask.
24. call echo: MODE_IN_COMMUNICATION, setCommunicationDevice speaker, speech-like modulated noise 5 s as USAGE_VOICE_COMMUNICATION, record VOICE_COMMUNICATION.
    Takes: speaker as is; speaker with AutomaticGainControl.create(session).setEnabled(false); earpiece. Second half only: echo level vs quiet, Calc.match. Save WAVs. WARN if echo is clearly audible.
    Always restore mode, device and volumes.
25. vibration, flash, IR, NFC. 26. cameras: each id, preview + full-size JPEG, not black, ask. 27. fingerprint: BiometricPrompt.
28. wifi: link, internet, download speed. 29. bluetooth: on, BLE scan. 30. gps: GnssStatus + fix, 60 s; indoors is WARN, no callback at all is FAIL. 31. sim: state, network, signal.
32. keystore: hardware-backed key, sign/verify. 33. Widevine level, open a session.
34. heavy web page (assets/heavy.html in WebView, results through a JS interface): WebGL2 with about 256 MB of textures and 20000 instanced objects, canvas 2D sprites,
    CSS 3D + backdrop blur, 8000-row DOM scroll, 4096x4096 image decodes, animated SVG filters, JS/WASM CPU. fps per part, lost contexts, JS errors.
35. heavy websites (separate WebView, NO JS interface, http/https only): Wikipedia World_War_II, m.youtube.com, theverge.com, amazon.in, timesofindia, google.com/maps,
    threejs.org/examples/webgl_animation_keyframes.html, webglsamples.org/aquarium/aquarium.html. 12 s each, auto scroll, load time, fps. Network errors = WARN;
    onRenderProcessGone = FAIL (return true, never crash).
36. background RAM, last: N.hog(min(1400 MB, 40 % of RAM)), which is about what BGMI used when Android killed it (808 MB + 661 MB swap).
    "Press Home, open Settings, take a screenshot, open 2 apps, come back after 20 s." Same process and N.hogCheck()==0 after >= 15 s away = PASS.
    New process = FAIL with the exit reason and time. Swiped away by the user = SKIP. Always N.hogFree().

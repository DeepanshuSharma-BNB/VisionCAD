# VisionCAD

[![Build and verify VisionCAD](https://github.com/DeepanshuSharma-BNB/VisionCAD/actions/workflows/android.yml/badge.svg)](https://github.com/DeepanshuSharma-BNB/VisionCAD/actions/workflows/android.yml)

VisionCAD 1.0 turns overlapping views of a still object into a textured 3D surface on your Android phone. Use a Ray-Ban Meta camera stream, import photos, or try the built-in ceramic vase.

| Start | Simulated glasses feed | Vase reconstruction |
| :---: | :---: | :---: |
| <img src="docs/home.png" alt="Scan options" width="240"> | <img src="docs/scan.png" alt="Capture with the synthetic video" width="240"> | <img src="docs/view.png" alt="Rotated mesh with gaps behind the vase" width="240"> |

**Coverage.** VisionCAD reconstructs the surface visible from the middle view. Hidden sides are missing. The mesh can include background and holes along depth edges. It has approximate dimensions and needs further work for a complete 360° solid or a watertight print.

## First scan

Use a 64-bit Android 12 or newer device with OpenGL ES 2.0. The APK includes ARM64 and x86-64 native libraries.

1. Choose **Try example**. The app renders nine views of a vase and runs them through the scanner. You can try this without glasses or a Meta account.
2. Drag to rotate and pinch to zoom. Switch between **Texture**, **Points**, **Wire** and **Depth**. Brighter parts of the depth view are closer to the camera. **Reset view** looks straight at the reference image.
3. For an approximate scale, tap **Set known distance**, select the two ends of a measured edge, enter its length in millimetres and tap **Apply scale**. Use **Measure or adjust scale** to check another distance. One scale factor applies to the whole model. Check critical dimensions with a physical tool.
4. **Save scan** keeps a copy in the app. **Export ZIP** writes a separate archive to `Downloads/VisionCAD/`.

## Capture your own object

Choose a stationary subject with a matte, detailed surface. Use diffuse light and keep the background still. Move sideways in a short arc while keeping the object inside the square crop. Aim for 8 to 16 overlapping views. Turning your head in place gives too little change in perspective to recover depth reliably.

### Ray-Ban Meta

1. Pair the glasses in Meta AI, enable its Developer Mode, then put on the glasses. This build uses the developer connection flow.
2. Choose **Connect glasses**. Grant Nearby devices access and complete registration in Meta AI.
3. Once connected, choose **Open preview** and allow access to the glasses camera. Wait for **LIVE**, then tap **Start scan**.
4. Follow the overlap and motion guidance. The app checks sharpness, matches and displacement before keeping a view. Tap **Finish scan** when you have enough views. The limit is 24.
5. Keep the app in the foreground. If the stream stops after collecting views, process or discard the retained views from the home screen. For an unstable connection, open **Scan guide** and turn off **High quality stream**.

### Photos

Choose **Import photos** and select up to 24 images in capture order. Use the same lens and zoom throughout. The scanner uses the central square of each image. Android photo pickers vary in how they return selection order. If your device reorders images, try the glasses stream. A single photo is enough for an estimated depth preview.

## How to read the result

| Result | Interpretation |
| --- | --- |
| Multi-view scan | OpenCV tracks shared details, checks camera motion, triangulates landmarks and aligns relative depths across accepted views. The app fills the spaces between these sparse measurements using interpolation and a MiDaS estimate when available. |
| AI depth estimate | A single view or insufficient parallax left no usable triangulation. Depth is inferred from appearance. Try more sideways motion, better overlap or a more textured subject. |
| Relative / Scaled | Model coordinates start in relative units. A reference length changes the units to approximate millimetres. It cannot correct lens or shape errors. |

The scanner processes 448 × 448 crops using an approximate focal length of 445 pixels. The surface grid has 161 × 161 vertices. The **matches** count is the number of triangulated landmarks. The denser grid includes inferred points.

## Export files

Extract the ZIP first. Open `surface.obj` with its material and texture in the same folder. Use a point cloud viewer to compare the dense surface with the sparse measurements.

| File | Contents |
| --- | --- |
| `surface.obj`, `surface.mtl`, `color.png` | Mesh, material and reference photo used as the texture |
| `surface.stl` | Binary triangle mesh without colour |
| `cloud.ply` | Dense colour point cloud |
| `matches.ply` | Triangulated points only, included for multi-view scans |
| `depth.png` | Near-bright depth preview |
| `README.txt` | Units, coordinate axes, view counts and scale factor |

## Privacy

VisionCAD performs reconstruction on the phone. The glasses connection uses Meta AI and the [Meta Wearables Device Access Toolkit](https://github.com/meta/meta-wearables-dat-android). The manifest opts out of DAT analytics. Photo import uses Android's picker. Saved projects include the reference image, thumbnail, depth preview, geometry and scale. The app keeps the other views in memory only. Uninstalling removes private projects. Deleting a project leaves exported ZIP files in Downloads. Each export contains the reference photo, including its background. Check it before sharing.

## Build and test

Use JDK 21, the Android SDK with platform 37 and Build Tools 37.0.0, and a shell with Bash, curl and sha256sum. Set `ANDROID_HOME` to the SDK directory. The Gradle wrapper pins the build version.

```bash
bash tools/model.sh
./gradlew :app:assembleDebug :app:assembleRelease
```

For instrumentation tests, use a fresh Android 15 emulator with hardware acceleration, Python 3 and FFmpeg with libx265. Use a disposable emulator because the tests create and delete sample scans and exports.

```bash
python3 tools/fixture.py
./gradlew :app:connectedDebugAndroidTest
```

The [Android workflow](.github/workflows/android.yml) also installs a temporarily signed release and opens the example before running the debug tests. The simulated glasses use Meta's MockDeviceKit with a generated video. Physical pairing, optics and real Bluetooth behaviour require checks on actual glasses.

### Version 1.0 verification

The [Android 15 test run](https://github.com/DeepanshuSharma-BNB/VisionCAD/actions/runs/50672989048) passed all three instrumentation tests. The screenshots above are from this run.

- The generated vase yielded 1,146 triangulated landmarks from 8 of 9 views. The test saved and reopened the model and checked that a 100 mm reference remained 100 mm in the exported OBJ.
- The synthetic three-plane scene produced a near-to-far depth ratio of 0.487 against a target of 0.500. A blank frame, duplicates and pure rotation did not produce new geometry.
- The simulated glasses produced a five-view reconstruction. The test also checked the camera permission prompt flow, stopping, reopening and backgrounding the preview.

These are controlled tests with synthetic images. They do not establish measurement accuracy on real objects.

## Sign a release locally

The release build produces an unsigned APK. Keep your own keystore outside this checkout. Enter the password at the prompt. The example uses an existing key with the alias `visioncad`.

```bash
tools="$ANDROID_HOME/build-tools/37.0.0"
apk=app/build/outputs/apk/release/app-release-unsigned.apk
"$tools/zipalign" -c -P 16 4 "$apk"
"$tools/apksigner" sign --ks "$HOME/private/visioncad.p12" --ks-key-alias visioncad \
  --out VisionCAD-1.0.0.apk "$apk"
"$tools/apksigner" verify --verbose --print-certs VisionCAD-1.0.0.apk
```

For updates, retain the application ID `dev.visioncad.scanner` and signing key, and increase `versionCode` in [app/build.gradle.kts](app/build.gradle.kts). Back up the key and password separately. Keep scans, credentials and recovery archives out of Git.

## Dependencies and credits

The app uses OpenCV 4.12.0, LiteRT 1.4.2, Meta Wearables DAT 1.2.0 and Jetpack Compose. The mock device and video are test dependencies. [The model script](tools/model.sh) verifies a pinned [LiteRT Community conversion](https://huggingface.co/litert-community/MiDaS-small) of [MiDaS v2.1 Small](https://github.com/isl-org/MiDaS) with SHA-256. See the [model licence](app/src/main/assets/MIDAS-LICENSE.txt) and Ranftl et al., *Towards Robust Monocular Depth Estimation*.

See [LICENSE](LICENSE) for the application source. Third-party components retain their own terms.

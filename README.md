# 3dViewer-

## RoomScan 3D • Android debug build

Native Java Android app for ARCore Depth devices. The target phone is the Galaxy S26 Ultra. Hardware compatibility, alignment, accuracy, and performance remain unverified. No device or emulator was used.

## Build and install

Use JDK 17 (tested with Temurin 17.0.21.1+2), SDK Platform 35 revision 2, Build Tools 34.0.0 and Platform Tools 35.0.2. Set ANDROID_HOME and JAVA_HOME. The wrapper pins Gradle 8.9 and checks its distribution hash. AGP is 8.7.3 and ARCore is 1.48.0. Run `./gradlew test lint assembleDebug`. After dependencies are cached, add `--offline`. The APK is under app/build/outputs/apk/debug. Install with `adb install -r app-debug.apk` or open the downloaded APK on the phone. Android may prompt for permission to install from the selected source. A different signing key requires a separate install or uninstall, which deletes local scans. Export first.

Provision Google Play Services for AR before going offline. No INTERNET permission, server, analytics or scan upload. Scanning, fusion, review, metadata handling, stereo preview and export run locally. Use internal storage for the document picker. Files exported outside the app are subject to the chosen provider's own sync settings. Camera images are sampled in memory. Finished scans contain XYZ, confidence and colour, including potentially sensitive room details. Android backup is disabled.

## Operation and limitations

* Start in good light near textured surfaces. Move slowly sideways. Tracking and a tracked origin anchor gate integration. The green top view marks occupied 10 cm XZ cells within 6 m either side of the initial position. White marks the start. Gaps can also be free space. Plane count includes tracked horizontal and vertical planes. There is no completeness percentage.
* Projection follows [Google's raw depth codelab](https://codelabs.developers.google.com/codelabs/arcore-rawdepthapi). Scale texture intrinsics independently to native depth width and height, read unsigned little-endian millimetres and confidence with independent strides, use ((u-cx)z/fx, (cy-v)z/fy, -z), then transform by the camera pose relative to a world-aligned anchor. The overlay reapplies the current anchor pose. Accept advancing timestamps, matching confidence timestamps, confidence ≥140 and 0.35–5 m. CPU colour uses texture-to-image transforms with YUV plane strides. In review, teal denotes missing RGB. PLY flags colour provenance per point.
* Fusion averages within 3 cm cells up to 180,000 cells. A single anchor reduces common drift. No loop closure or correction of local distortions. Frame sampling stays on the GL thread, fusion and file I/O run on workers. Pause before inspecting. Drag to orbit, pinch to zoom, slide two fingers to pan.
* Finish saves a versioned scan in private storage by atomic rename. Wait for confirmation before exiting. Unfinished sessions do not survive process death. Library scans reopen for review and PLY export. Clear discards the current view. Library deletion requires confirmation.
* Plan after Finish uses the 1st–99th percentile X and Z spans. The editable rectangle can be biased by rotation, clutter or missing walls. The initial uncertainty is one voxel plus sensitivity to trimming another percentile, not a calibrated confidence interval. Enter an independently measured scan reference and tape reference in metres. The tape/scan ratio must be 0.8–1.2. The default 1/1 is neutral. Edits persist per scan and apply only to the plan. No automatic wall polygon extraction.
* Separate mesh milestone: OBJ samples up to 60,000 observed local triangles from neighbouring depth grid samples with valid confidence and edges ≤8 cm. No filling missing cells. Patches can overlap and remain disconnected. Export OBJ before clearing or closing the session. The saved library retains points only. No watertight mesh or GLB.

## Experimental spatial HEIC

Use HEIC to select a local file up to 32 MiB. Keep any real Samsung sample on the phone and out of version control. The parser checks item types, locations, thumbnail and auxiliary references, dimensions and an ordered ster pair separate from the primary. Original bytes including XMP remain unchanged. Temporary copies select each candidate via pitm for the platform decoder. Decoded dimensions must agree and downsampled views must differ from each other and the primary. Some Android decoders ignore item selection or cannot decode hidden or tiled items. Android 26 has no guaranteed HEIF support. Failure is reported, with no primary-image fallback. Only a subset of HEIF is supported.

The preview stacks candidate left, right and sparse disparity. A dominant vertical offset is compensated for near-rectified pairs. Matching uses patch costs, uniqueness and reverse consistency. Black indicates rejected matches. This is experimental, with no general lens rectification, verified Samsung calibration, baseline units, metric stereo reconstruction, registration, JNI decoder or vendor capture control. No sample constants are assumed. No imported data enters the AR scan.

## Physical acceptance checklist • pending

1. Record phone model, OS, AR services version and APK hash. Grant camera permission after testing denial. Confirm depth support. Switch to airplane mode after provisioning.
2. Tape the room independently. Record actual lengths. Scan all walls with overlapping passes at several heights. Check growing coverage, corner alignment, colour on asymmetric targets, plane count and gaps at low confidence.
3. Pause, move, resume and background/restore. Confirm retained point count, no growth while paused, and no duplicated walls on return to the start. Cover the lens and verify fusion stops when tracking is lost.
4. Finish and review. Orbit, pinch, pan, export locally, then restart and reopen from Library. Compare point counts and colours. Inspect PLY vertex count and rows in a local viewer, and OBJ faces when available. Test delete cancellation and confirmation on a disposable scan.
5. Record both raw plan spans and any corrections. Check a separate known reference. For each axis report signed error in cm as 100 × (estimate − tape) and absolute percent as 100 × |estimate − tape| / tape. Repeat three times and report the spread. Do not use the same dimension for calibration and independent acceptance.
6. If available, select the actual Samsung HEIC locally. Verify view order and resolution against independent item inspection. Reject duplicates, thumbnails and implausible disparity. Confirm the original file hash and live cloud remain unchanged.

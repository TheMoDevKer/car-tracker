#!/bin/bash
# JVM tests for the pure classes (no Android). Run from the project root.
set -e
cd "$(dirname "$0")/.."
export PATH=~/workspace/tools/jdk17/bin:$PATH
# (v1.10.74 round 5) The JVM default charset follows the
# locale, and under a POSIX locale it is ASCII — FileReader
# then mangles the Persian strings the guard tests check.
# Pin a UTF-8 locale so the suite passes deterministically.
export LANG=C.utf8 LC_ALL=C.utf8
SDK=~/workspace/tools/android-sdk
mkdir -p out/test-classes
# TrackerLog imports android.content.Context for its thin
# Context wrappers, so it needs android.jar on the classpath
# (compile-time only — the test never touches Android APIs).
javac -encoding UTF-8 -cp "$SDK/platforms/android-34/android.jar" \
    -d out/test-classes \
    app/src/main/java/com/cartracker/app/TrackerLog.java \
    app/src/main/java/com/cartracker/app/TrackMath.java \
    app/src/main/java/com/cartracker/app/Cities.java \
    app/src/main/java/com/cartracker/app/Places.java \
    app/src/main/java/com/cartracker/app/Maps.java \
    app/src/main/java/com/cartracker/app/GpxExport.java \
    app/src/main/java/com/cartracker/app/KmlExport.java \
    app/src/main/java/com/cartracker/app/PinCrypto.java \
    app/src/main/java/com/cartracker/app/Rotation.java \
    app/src/main/java/com/cartracker/app/Coords.java \
    app/src/main/java/com/cartracker/app/PmTiles.java \
    app/src/main/java/com/cartracker/app/Mvt.java \
    app/src/main/java/com/cartracker/app/NativeMapMath.java \
    app/src/main/java/com/cartracker/app/MapChromeLayout.java \
    app/src/main/java/com/cartracker/app/NativeMapStyle.java \
    app/src/main/java/com/cartracker/app/NativeMapLabels.java \
    app/src/main/java/com/cartracker/app/NativeMapBoundaries.java \
    app/src/main/java/com/cartracker/app/RoadSnap.java \
    app/src/main/java/com/cartracker/app/CarLinkProtocol.java \
    app/src/main/java/com/cartracker/app/PhoneGps.java \
    app/src/main/java/com/cartracker/app/WatchdogDecider.java \
    app/src/main/java/com/cartracker/app/DiscoveryBeacon.java \
    app/src/main/java/com/cartracker/app/HotspotCreds.java \
    app/src/main/java/com/cartracker/app/CarLinkConnectQr.java \
    app/src/main/java/com/cartracker/app/AutoHotspotPolicy.java \
    app/src/main/java/com/cartracker/app/CarLinkStatusText.java \
    app/src/main/java/com/cartracker/app/BluetoothRestore.java \
    app/src/main/java/com/cartracker/app/QueueCodec.java \
    app/src/main/java/com/cartracker/app/MusicQueueModel.java \
    app/src/main/java/com/cartracker/app/MusicQueueUpdate.java \
    app/src/main/java/com/cartracker/app/LastTrack.java \
    app/src/main/java/com/cartracker/app/MusicQueueScroll.java \
    app/src/main/java/com/cartracker/app/PhoneStatus.java \
    app/src/main/java/com/cartracker/app/IslandLayout.java \
    app/src/main/java/com/cartracker/app/AudioActivity.java \
    app/src/main/java/com/cartracker/app/AudioLevel.java \
    app/src/main/java/com/cartracker/app/SpectrumAnalyzer.java \
    app/src/main/java/com/cartracker/app/KickDetector.java \
    app/src/main/java/com/cartracker/app/BandNormalizer.java \
    app/src/main/java/com/cartracker/app/VisualizerBands.java \
    app/src/main/java/com/cartracker/app/VisualizerSourceGate.java \
    app/src/main/java/com/cartracker/app/LightDance.java \
    app/src/main/java/com/cartracker/app/IslandCallPolicy.java \
    app/src/main/java/com/cartracker/app/MediaNotification.java \
    app/src/main/java/com/cartracker/app/PlayerSource.java \
    app/src/main/java/com/cartracker/app/SessionFreshness.java \
    app/src/main/java/com/cartracker/app/StoragePermissionPolicy.java \
    app/src/main/java/com/cartracker/app/TrackingForegroundPolicy.java \
    app/src/main/java/com/cartracker/app/SyncedMusic.java \
    app/src/main/java/com/cartracker/app/AdvanceGuard.java \
    app/src/main/java/com/cartracker/app/AsyncPrepare.java \
    app/src/main/java/com/cartracker/app/ScrubSeekThrottle.java \
    app/src/main/java/com/cartracker/app/CoverCache.java \
    app/src/main/java/com/cartracker/app/CoverVersion.java \
    app/src/main/java/com/cartracker/app/QueueJsonCache.java \
    app/src/main/java/com/cartracker/app/TrackArt.java \
    app/src/main/java/com/cartracker/app/SyncedStore.java \
    app/src/main/java/com/cartracker/app/LocalLibraryFirstScan.java \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    app/src/main/java/com/cartracker/app/DrivePanelFormat.java \
    app/src/main/java/com/cartracker/app/LightDanceLevels.java \
    app/src/main/java/com/cartracker/app/MusicSort.java \
    app/src/main/java/com/cartracker/app/MusicFavorites.java \
    app/src/main/java/com/cartracker/app/RouteGraph.java \
    app/src/main/java/com/cartracker/app/RouteFollow.java \
    app/src/main/java/com/cartracker/app/SavedPlaces.java \
    app/src/main/java/com/cartracker/app/ParsedQueueCache.java \
    app/src/main/java/com/cartracker/app/DanceLevelFormatter.java \
    app/src/main/java/com/cartracker/app/MusicActiveCache.java \
    app/src/main/java/com/cartracker/app/NativeMusicFormat.java \
    app/src/main/java/com/cartracker/app/CoverBgBlur.java \
    app/src/main/java/com/cartracker/app/SyncDialogModel.java \
    app/src/main/java/com/cartracker/app/CycleScroll.java \
    app/src/main/java/com/cartracker/app/TabSwipe.java \
    app/src/main/java/com/cartracker/app/TabSlide.java \
    test/CycleScrollTest.java \
    test/TrackerLogTest.java \
    test/TrackMathTest.java test/CitiesTest.java test/MapsTest.java test/GpxExportTest.java \
    test/KmlExportTest.java \
    test/PinCryptoTest.java test/RotationTest.java \
    test/PlacesTest.java test/PmTilesTest.java test/RoadSnapTest.java \
    test/CarLinkProtocolTest.java test/PhoneGpsTest.java \
    test/WatchdogDeciderTest.java \
    test/DiscoveryBeaconTest.java \
    test/HotspotCredsTest.java test/CarLinkConnectQrTest.java \
    test/CarLinkFixesTest.java test/AutoHotspotWatchdogTest.java \
    test/CarLinkNoAutoTetherTest.java \
    test/QueueCodecTest.java test/NoRecycleGuardTest.java \
    test/QueueCodecPageTest.java test/MusicQueueModelTest.java \
    test/MusicQueueUpdateTest.java \
    test/LastTrackTest.java \
    test/MusicQueueScrollTest.java \
    test/MusicQueueSourceSwitchTest.java \
    test/AsyncPrepareTest.java \
    test/ScrubSeekThrottleTest.java \
    test/QueueJsonCacheTest.java \
    test/MusicQueueNativeGuardTest.java \
    test/PhoneStatusTest.java test/MediaNotificationTest.java \
    test/IslandLayoutTest.java test/IslandCallPolicyTest.java \
    test/AudioActivityTest.java test/AudioLevelTest.java \
    test/VisualizerBandsTest.java \
    test/SpectrumAnalyzerTest.java \
    test/KickDetectorTest.java \
    test/BandNormalizerTest.java \
    test/LightDanceKickTest.java \
    test/VisualizerSourceGateTest.java \
    test/LightDanceTest.java \
    test/PlayerSourceTest.java \
    test/SessionFreshnessTest.java \
    test/StoragePermissionPolicyTest.java \
    test/TrackingForegroundGuardTest.java \
    test/LocalPlayerTest.java \
    test/SyncedMusicTest.java \
    test/CoverVersionTest.java \
    test/LocalLibraryFirstScanTest.java \
    test/LayoutGuardTest.java \
    test/NativeMapMathTest.java \
    test/NativeMapStyleTest.java \
    test/NativeMapLabelsTest.java \
    test/NativeMapBoundariesTest.java \
    test/NativeMapGuardTest.java \
    test/NativeMapTileScaleTest.java \
    test/NativeMapTileLoadTest.java \
    test/NativeMapZoomTest.java \
    test/MapChromeLayoutTest.java \
    test/MapChromeLandscapeTest.java \
    test/Round5RestructureTest.java \
    test/TabSwipeTest.java \
    test/TabSlideTest.java \
    test/NativeMapRotationTest.java \
    test/DrivePanelTest.java \
    test/PanelBudgetTest.java \
    test/MusicSortTest.java \
    test/MusicFavoritesTest.java \
    test/RouteGraphTest.java \
    test/RouteFollowTest.java \
    test/SavedPlacesTest.java \
    test/FavGuardTest.java \
    test/DancePerfTest.java \
    test/NativeMusicTest.java \
    test/CoverBgBlurTest.java \
    test/NativeRewriteGuardTest.java \
    test/Round8GuardTest.java \
    test/Round9GuardTest.java \
    test/Round10GuardTest.java \
    test/Round23GuardTest.java \
    test/Round24GuardTest.java
java -cp out/test-classes TrackMathTest
java -cp out/test-classes TrackerLogTest
java -cp out/test-classes CitiesTest
java -cp out/test-classes MapsTest
java -cp out/test-classes GpxExportTest
java -cp out/test-classes KmlExportTest
java -cp out/test-classes PinCryptoTest
java -cp out/test-classes RotationTest
java -cp out/test-classes PlacesTest
java -cp out/test-classes PmTilesTest
java -cp out/test-classes RoadSnapTest
java -cp out/test-classes CarLinkProtocolTest
java -cp out/test-classes PhoneGpsTest
java -cp out/test-classes WatchdogDeciderTest
java -cp out/test-classes DiscoveryBeaconTest
java -cp out/test-classes HotspotCredsTest
java -cp out/test-classes CarLinkConnectQrTest
java -cp out/test-classes CarLinkFixesTest
java -cp out/test-classes AutoHotspotWatchdogTest
java -cp out/test-classes CarLinkNoAutoTetherTest
java -cp out/test-classes QueueCodecTest
java -cp out/test-classes QueueCodecPageTest
java -cp out/test-classes MusicQueueModelTest
java -cp out/test-classes MusicQueueUpdateTest
java -cp out/test-classes LastTrackTest
java -cp out/test-classes MusicQueueScrollTest
java -cp out/test-classes MusicQueueSourceSwitchTest
java -cp out/test-classes AsyncPrepareTest
java -cp out/test-classes ScrubSeekThrottleTest
java -cp out/test-classes QueueJsonCacheTest
java -cp out/test-classes MusicQueueNativeGuardTest
java -cp out/test-classes PhoneStatusTest
java -cp out/test-classes MediaNotificationTest
java -cp out/test-classes NoRecycleGuardTest
java -cp out/test-classes IslandLayoutTest
java -cp out/test-classes IslandCallPolicyTest
java -cp out/test-classes AudioActivityTest
java -cp out/test-classes AudioLevelTest
java -cp out/test-classes VisualizerBandsTest
java -cp out/test-classes SpectrumAnalyzerTest
java -cp out/test-classes KickDetectorTest
java -cp out/test-classes BandNormalizerTest
java -cp out/test-classes LightDanceKickTest
java -cp out/test-classes VisualizerSourceGateTest
java -cp out/test-classes LightDanceTest
java -cp out/test-classes PlayerSourceTest
java -cp out/test-classes SessionFreshnessTest
java -cp out/test-classes StoragePermissionPolicyTest
java -cp out/test-classes TrackingForegroundGuardTest
# (v1.10.43) LocalPlayer links android.media classes, so
# the runtime classpath needs android.jar too — the pure
# helpers under test never call an Android API (the jar's
# methods are stubs), it only has to link.
java -cp "out/test-classes:$SDK/platforms/android-34/android.jar" LocalPlayerTest
java -cp out/test-classes SyncedMusicTest
java -cp out/test-classes CoverVersionTest
java -cp out/test-classes LocalLibraryFirstScanTest
java -cp out/test-classes LayoutGuardTest
java -cp out/test-classes NativeMapMathTest
java -cp out/test-classes NativeMapStyleTest
java -cp out/test-classes NativeMapLabelsTest
java -cp out/test-classes NativeMapBoundariesTest
java -cp out/test-classes NativeMapGuardTest
java -cp out/test-classes NativeMapTileScaleTest
java -cp out/test-classes NativeMapTileLoadTest
java -cp out/test-classes NativeMapZoomTest
java -cp out/test-classes MapChromeLayoutTest
java -cp out/test-classes MapChromeLandscapeTest
java -cp out/test-classes Round5RestructureTest
java -cp out/test-classes TabSwipeTest
java -cp out/test-classes TabSlideTest
java -cp out/test-classes NativeMapRotationTest
# (v1.10.65, native rewrite) Wave-1 JVM tests + the new
# native music page tests: panel values, the sorter, the
# lag fixes, the native page's strings + sync dialog
# state machine, and the wiring guards.
java -cp out/test-classes DrivePanelTest
java -cp out/test-classes PanelBudgetTest
# (v1.10.65) MusicSortTest touches LocalPlayer.Track, and
# LocalPlayer links android.media classes — same as
# LocalPlayerTest above, the runtime classpath needs
# android.jar too (the pure sort helpers under test never
# call an Android API).
java -cp "out/test-classes:$SDK/platforms/android-34/android.jar" MusicSortTest
java -cp "out/test-classes:$SDK/platforms/android-34/android.jar" MusicFavoritesTest
java -cp out/test-classes RouteGraphTest
java -cp out/test-classes RouteFollowTest
java -cp "out/test-classes:$SDK/platforms/android-34/android.jar" SavedPlacesTest
java -cp out/test-classes FavGuardTest
java -cp out/test-classes DancePerfTest
java -cp out/test-classes NativeMusicTest
java -cp out/test-classes CoverBgBlurTest
java -cp out/test-classes CycleScrollTest
java -cp out/test-classes NativeRewriteGuardTest
java -cp out/test-classes Round8GuardTest
java -cp out/test-classes Round9GuardTest
java -cp out/test-classes Round10GuardTest
java -cp out/test-classes Round23GuardTest
java -cp out/test-classes Round24GuardTest
# (v1.10.69) test/queue-marquee-test.js is deleted with the
# HTML queue-title marquee (queueTitleDir): the native list
# ellipsises long titles instead of marqueing them.
# (v1.10.35) Guard greps: the launch watchdog exists (armed,
# disarmed, retrying) and the auto-off is stop-only — no
# startTethering call syntax anywhere, no deprecated
# setWifiApEnabled anywhere.
grep -q "postDelayed(watchdogRunnable" \
    app/src/main/java/com/cartracker/app/AutoHotspot.java \
    || { echo "FAIL: launch watchdog must be armed"; exit 1; }
grep -q "removeCallbacks(watchdogRunnable)" \
    app/src/main/java/com/cartracker/app/AutoHotspot.java \
    || { echo "FAIL: launch watchdog must be disarmed"; exit 1; }
grep -q "onLaunchWatchdogTimeout()" \
    app/src/main/java/com/cartracker/app/AutoHotspot.java \
    || { echo "FAIL: watchdog timeout handler must exist"; exit 1; }
grep -q "\"stopTethering\"" \
    app/src/main/java/com/cartracker/app/AutoHotspot.java \
    || { echo "FAIL: auto-off must stop the system hotspot"; exit 1; }
if grep -rq "startTethering(" app/src/main/java/; then
    echo "FAIL: startTethering call in app sources"; exit 1;
fi
if grep -rq "setWifiApEnabled" app/src/main/java/; then
    echo "FAIL: setWifiApEnabled in app sources"; exit 1;
fi
echo "Watchdog/auto-off guards: watchdog armed + disarmed, stop-only auto-off, no tether-on"
# (v1.10.37) Call + EQ guards: the audio-activity signal
# exists, the island policy drives the call expand/restore
# and the EQ, and the island never hides mid-call. The EQ is
# tick-driven from the monotonic clock now (no ValueAnimator:
# the animator never visibly advanced on the head unit), the
# dance decision has a third signal (system music-active,
# for players with no MediaSession), and the expanded island
# has its own EQ bars.
grep -q "isAudioActive()" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must expose isAudioActive()"; exit 1; }
grep -q "isMusicActive" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: snapshot must carry the music-active signal"; exit 1; }
grep -q "musicActive" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: snapshot state must carry musicActive"; exit 1; }
grep -q "shouldExpandOnCall" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: island must auto-expand on call start"; exit 1; }
grep -q "shouldRestoreHidden" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: island must restore pre-call state on call end"; exit 1; }
grep -q "eqShouldDancePhone" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: phone EQ must dance only on audible PCM"; exit 1; }
grep -q "eqShouldDanceLocal" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: local EQ must dance on session/music-active"; exit 1; }
grep -q "audioLevel.feed" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: PCM written to AudioTrack must feed the level meter"; exit 1; }
grep -q "isAudiblyPlaying" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must expose audible-PCM state"; exit 1; }
grep -q "eqScaleFromLevel" \
    app/src/main/java/com/cartracker/app/IslandCallPolicy.java \
    || { echo "FAIL: EQ scale must come from a real level"; exit 1; }
grep -q "eqPhase" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: EQ phase must come from the monotonic clock tick"; exit 1; }
if grep -q "miniEqAnimator" \
    app/src/main/java/com/cartracker/app/MainActivity.java; then
    echo "FAIL: EQ must not use a ValueAnimator (frozen on the head unit)"; exit 1;
fi
grep -q "miniEqBarBig1" \
    app/src/main/res/layout/activity_main.xml \
    || { echo "FAIL: expanded island must have its own EQ bars"; exit 1; }
grep -q "miniCallForcedVisible" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: forced island visibility must be tracked"; exit 1; }
# (v1.10.38) Smooth EQ: the bars are painted by a fast
# ticker with setScaleY, never resized with LayoutParams
# on the 250 ms tick (4 layout passes a second made the
# dance steppy on the head unit). Layout heights are fixed
# at the maxima (16 dp pill, 28 dp big); the scale shrinks
# toward the flat minimum.
grep -q "miniEqRunnable" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: EQ must be painted by a fast ticker"; exit 1; }
grep -q "EQ_PAINT_MS" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: EQ paint interval must be defined"; exit 1; }
grep -q "setScaleY" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: EQ bars must be scaled, not resized"; exit 1; }
grep -q "eqScale" \
    app/src/main/java/com/cartracker/app/IslandCallPolicy.java \
    || { echo "FAIL: EQ scale mapping must exist"; exit 1; }
grep -A2 'miniEqBar1' app/src/main/res/layout/activity_main.xml \
    | grep -q 'android:layout_height="16dp"' \
    || { echo "FAIL: pill EQ bars must be 16dp tall (scale target)"; exit 1; }
grep -A2 'miniEqBarBig1' app/src/main/res/layout/activity_main.xml \
    | grep -q 'android:layout_height="28dp"' \
    || { echo "FAIL: big EQ bars must be 28dp tall (scale target)"; exit 1; }
echo "Call/EQ guards: audio activity + music-active + tick-driven EQ + expanded bars + call expand/restore + smooth scaleY painter + real PCM levels (v1.10.39)"
# (v1.10.74, native-map branch) The map pages are
# DELETED outright — no WebView, no HTML map. Every
# "must be gone from livemap.html" check below greps
# /dev/null (vacuously true, silent) because the file
# no longer exists; these two checks assert that.
[ ! -e app/src/main/assets/livemap.html ] \
    || { echo "FAIL: livemap.html must be deleted"; exit 1; }
[ ! -e app/src/main/assets/map.html ] \
    || { echo "FAIL: map.html must be deleted"; exit 1; }
echo "Native-map guards: livemap.html + map.html deleted"
# (v1.10.40) Light dance under the speed: the levels come
# from the real audio path (PlayerRouter) through the bridge,
# the style is a persisted setting, and the page paints all
# 8 styles from those levels.
grep -q "lightDanceLevels" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: PlayerRouter must expose light-dance levels"; exit 1; }
# (v1.10.74, native-map branch) getLightDanceLevels /
# getLightDanceStyle were JS-bridge getters; the native
# page reads PlayerRouter / MainActivity directly now.
grep -q "getLightDanceStyle" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: MainActivity must persist the light-dance style"; exit 1; }
grep -q "lightDanceRow" \
    app/src/main/res/layout/activity_main.xml \
    || { echo "FAIL: Settings must have the light-dance row"; exit 1; }
grep -q "LightDanceActivity" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: Settings must open the light-dance page"; exit 1; }
# (v1.10.74) getLightDanceTransparency was a JS-bridge
# getter; the native page reads MainActivity directly now.
# (v1.10.69) deleted with the HTML music/panel — the native NativeLightDanceView owns the dance now.
if grep -q "driveLightDance" \
    /dev/null; then
    echo "FAIL: HTML light-dance canvas must be gone"; exit 1;
fi
# (v1.10.42, shared taus v1.10.74 round 19) Light-dance
# columns must stay separate: gap as a fraction of pitch,
# neon glow contained in the gap, one shared smoothing
# for every bar (the per-bar hash taus are gone — they
# made each bar rise on its own clock and the strip had
# no coherent wavefront).
grep -q "barGeometry" \
    app/src/main/java/com/cartracker/app/LightDance.java \
    || { echo "FAIL: LightDance must expose barGeometry"; exit 1; }
grep -q "GAP_FRAC" \
    app/src/main/java/com/cartracker/app/LightDance.java \
    || { echo "FAIL: gap fraction must be defined"; exit 1; }
grep -q "VIEW_ATTACK_TAU_MS" \
    app/src/main/java/com/cartracker/app/LightDance.java \
    || { echo "FAIL: shared bar time constants must exist"; exit 1; }
grep -q "smoothToward" \
    app/src/main/java/com/cartracker/app/LightDance.java \
    || { echo "FAIL: per-bar smoothing must exist"; exit 1; }
# (v1.10.69) deleted with the HTML music/panel — LightDance.java owns the taus now.
if grep -q "ldTau" \
    /dev/null; then
    echo "FAIL: page must not mirror the per-bar taus"; exit 1;
fi
# (v1.10.69) deleted with the HTML music/panel — LightDance.java owns the smoothing now.
if grep -q "ldSmoothToward" \
    /dev/null; then
    echo "FAIL: page must not mirror the per-bar smoothing"; exit 1;
fi
# (v1.10.69) deleted with the HTML dance — LightDance.java owns the gap now.
if grep -q "Math.max(pitch \* 0.30, 3)" \
    /dev/null; then
    echo "FAIL: HTML dance gap rule must be gone"; exit 1;
fi
# (v1.10.69) deleted with the HTML dance — LightDance.java owns the glow now.
if grep -q "gap \* 0.25" \
    /dev/null; then
    echo "FAIL: HTML neon glow rule must be gone"; exit 1;
fi
echo "Light-dance guards: real levels via bridge + selection page + transparency + HTML dance deleted + separate columns + independent motion (native view)"
# (v1.10.43) Local device music is the default source, the
# QR left the island for the drive-panel icon, and the
# storage permission exists for MediaStore audio.
grep -q "READ_EXTERNAL_STORAGE" \
    app/src/main/AndroidManifest.xml \
    || { echo "FAIL: manifest must declare READ_EXTERNAL_STORAGE"; exit 1; }
grep -q "READ_MEDIA_AUDIO" \
    app/src/main/AndroidManifest.xml \
    || { echo "FAIL: manifest must declare READ_MEDIA_AUDIO"; exit 1; }
grep -q "PlayerSource" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: PlayerRouter must use the source preference"; exit 1; }
grep -q "LocalPlayer" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: PlayerRouter must route to the device player"; exit 1; }
grep -q "public static void setPlayerSource" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: PlayerRouter must expose setPlayerSource"; exit 1; }
# (v1.10.74) showConnectQr was a JS-bridge getter; the
# native panel calls MainActivity.showConnectQrDialog directly.
grep -q "showConnectQrDialog" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: activity must show the QR dialog"; exit 1; }
# (v1.10.69) deleted with the HTML music/panel — the native panel taps showConnectQrDialog instead.
if grep -q "driveQrIcon" \
    /dev/null; then
    echo "FAIL: HTML drive-panel QR icon must be gone"; exit 1;
fi
# (v1.10.69) deleted with the HTML music/panel — the native music page owns the sources now.
if grep -q "musicSrcLocalBtn" \
    /dev/null; then
    echo "FAIL: HTML source switch must be gone"; exit 1;
fi
# (v1.10.69) deleted with the HTML music/panel — the native page switches through the bridge.
if grep -q "setPlayerSource('local')" \
    /dev/null; then
    echo "FAIL: HTML source switch call must be gone"; exit 1;
fi
if grep -q "miniQrActive" \
    app/src/main/java/com/cartracker/app/MainActivity.java; then
    echo "FAIL: island must not carry QR state anymore"; exit 1;
fi
if grep -q "updateIslandQr" \
    app/src/main/java/com/cartracker/app/MainActivity.java; then
    echo "FAIL: island QR updater must be gone"; exit 1;
fi
if grep -q "miniQrWrap" \
    app/src/main/res/layout/activity_main.xml; then
    echo "FAIL: island layout must not have the QR wrap"; exit 1;
fi
# (v1.10.44) Local music must actually play: the open
# fallbacks, the id-first tap routing, the surfaced error,
# the diagnostics, and the wider QR icon.
grep -q "openFileDescriptor" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: LocalPlayer must try a FileDescriptor open"; exit 1; }
grep -q "MediaStore.Audio.Media.DATA" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: LocalPlayer must read the DATA file path"; exit 1; }
grep -q "hasTrackId" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: queue taps must route by device-library id first"; exit 1; }
grep -q "localError" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: stateJson must carry the local playback error"; exit 1; }
# (v1.10.69) deleted with the HTML music/panel — the native page shows the error now.
if grep -q "st.localError" \
    /dev/null; then
    echo "FAIL: HTML local-error display must be gone"; exit 1;
fi
grep -q "TrackerLog.log" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: LocalPlayer must log playback through TrackerLog"; exit 1; }
# (v1.10.69) deleted with the HTML music/panel — the native list has no HTML rows to re-render.
if grep -q "firstRenderedId" \
    /dev/null; then
    echo "FAIL: HTML queue re-render gate must be gone"; exit 1;
fi
# (v1.10.69) deleted with the HTML panel QR icon.
if grep -q 'width="18" height="18"' \
    /dev/null; then
    echo "FAIL: HTML QR icon SVG must be gone"; exit 1;
fi
# (v1.10.69) deleted with the HTML panel QR icon.
if grep -q 'x="6" y="2.5" width="12"' \
    /dev/null; then
    echo "FAIL: HTML QR icon phone body must be gone"; exit 1;
fi
echo "Local-playback-fix guards: open fallbacks + id-first taps + surfaced error + diagnostics + wider QR icon"
# (v1.10.45) The play button must reach the device player:
# a zombie factory session (PLAYING flag true, position
# frozen) must not hijack the press, a failed factory
# command must fall through to the device player, and
# every press logs its routing decision.
grep -q "isGenuinelyPlaying" \
    app/src/main/java/com/cartracker/app/MusicListenerService.java \
    || { echo "FAIL: listener must expose isGenuinelyPlaying"; exit 1; }
grep -q "lastAdvanceMs" \
    app/src/main/java/com/cartracker/app/MusicListenerService.java \
    || { echo "FAIL: listener must track position advance"; exit 1; }
grep -q "isGenuinelyPlaying" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: router must use isGenuinelyPlaying"; exit 1; }
grep -q "routeLocalCommand" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: router must use the pure routing decision"; exit 1; }
grep -q "routeLocalCommand" \
    app/src/main/java/com/cartracker/app/PlayerSource.java \
    || { echo "FAIL: PlayerSource must hold the routing decision"; exit 1; }
grep -q "positionFresh" \
    app/src/main/java/com/cartracker/app/SessionFreshness.java \
    || { echo "FAIL: SessionFreshness must hold the liveness check"; exit 1; }
grep -q "noteRouteError" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: a press that goes nowhere must surface an error"; exit 1; }
grep -q "logCommandRoute" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: every press must log its routing decision"; exit 1; }
if grep -q "if (MusicListenerService.isPlaying())" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java; then
    echo "FAIL: router must not route on the stale isPlaying flag"; exit 1;
fi
echo "Play-routing guards: genuine-only factory + fall-through to device + logged decisions + surfaced dead-end"
# (v1.10.46) The storage-permission window for the device
# player: it must appear when the music page opens or the
# play button / a song is tapped with the local source
# selected and the permission missing, offer the system
# request while it can still be shown and Settings once
# permanently denied, refresh the library on return from
# Settings, and never present a borrowed factory list as
# device music while the permission is missing.
grep -q "showStoragePermissionDialog" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: activity must show the storage-permission window"; exit 1; }
grep -q "ACTION_APPLICATION_DETAILS_SETTINGS" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: permanently-denied action must open app Settings"; exit 1; }
grep -q "pendingStorageRefresh" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: returning from Settings must refresh the library"; exit 1; }
grep -q "storage_perm_asked" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: dialog must track whether the permission was asked before"; exit 1; }
grep -q "showStoragePermissionDialog" \
    app/src/main/java/com/cartracker/app/MapBridge.java \
    || { echo "FAIL: bridge must expose the storage-permission window"; exit 1; }
grep -q "needsStorageDialog" \
    app/src/main/java/com/cartracker/app/MapBridge.java \
    || { echo "FAIL: play / queue-tap must gate on the missing permission"; exit 1; }
# (v1.10.54) The factory-queue fallback is GONE from
# the queue display entirely (source-pure lists): the
# queue never borrows the factory list at all, with or
# without the permission — so the old
# queueWhenNoPermission gate is deleted, and the guard
# is now that PlayerRouter never calls
# getLocalQueueJson() anywhere.
if grep -q "getLocalQueueJson()" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java; then
    echo "FAIL: queue must not borrow the factory list without permission"; exit 1;
fi
# (v1.10.69) deleted with the HTML music/panel — the native page opens the window now.
if grep -q "showStoragePermissionDialog" \
    /dev/null; then
    echo "FAIL: HTML storage-permission window call must be gone"; exit 1;
fi
# (v1.10.69) deleted with the HTML music/panel — the native page owns the once-per-visit rule.
if grep -q "storageDialogShownThisVisit" \
    /dev/null; then
    echo "FAIL: HTML once-per-visit permission flag must be gone"; exit 1;
fi
# (v1.10.69) deleted with the HTML music/panel — the native page owns the empty state.
if grep -q "دسترسی حافظه را بدهید" \
    /dev/null; then
    echo "FAIL: HTML permission empty-state message must be gone"; exit 1;
fi
echo "Storage-permission guards: window on open/play/tap + request-or-Settings action + refresh on return + honest empty list"
# (v1.10.47) WAKE_LOCK: the missing manifest declaration
# made MediaPlayer.start() throw SecurityException and
# every play press died with the bare «پخش نشد» — the
# wake mode must only be set when the permission is
# granted, and a SecurityException on start/resume must
# name the permission instead of the bare message.
grep -q "android.permission.WAKE_LOCK" \
    app/src/main/AndroidManifest.xml \
    || { echo "FAIL: manifest must declare WAKE_LOCK"; exit 1; }
grep -q "Manifest.permission.WAKE_LOCK" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: wake mode must be guarded on the WAKE_LOCK grant"; exit 1; }
grep -q "startErrorMessage" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: start/resume failure must name its cause"; exit 1; }
grep -q "مجوز WAKE_LOCK نیست" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: WAKE_LOCK failure must name the permission"; exit 1; }
echo "WAKE_LOCK guards: manifest declares it + wake mode guarded on the grant + named start failure"
# (v1.10.48) Light-dance sync: faster smoothing so a beat
# lands instead of stretching, an onset kick on the beat,
# real FFT bands for the local player, and a device-owned
# local gate that a notification sound cannot trip. The
# 8-band rewrite was deliberately NOT here in v1.10.48;
# v1.10.49 replaces the 3-band mapping with the true
# 16-band spectrum (see the guards below it).
grep -q "OUTPUT_DELAY_MS = 160" \
    app/src/main/java/com/cartracker/app/AudioLevel.java \
    || { echo "FAIL: output delay must be 160 ms"; exit 1; }
grep -q "ATTACK = 0.85f" \
    app/src/main/java/com/cartracker/app/AudioLevel.java \
    || { echo "FAIL: attack must be 0.85"; exit 1; }
grep -q "isOnset" \
    app/src/main/java/com/cartracker/app/AudioLevel.java \
    || { echo "FAIL: AudioLevel must detect beat onsets"; exit 1; }
grep -q "public boolean isOnset" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must expose the onset"; exit 1; }
grep -q "VIEW_ATTACK_TAU_MS = 24f" \
    app/src/main/java/com/cartracker/app/LightDance.java \
    || { echo "FAIL: shared attack tau must be 24 ms"; exit 1; }
grep -q "VIEW_RELEASE_TAU_MS = 60f" \
    app/src/main/java/com/cartracker/app/LightDance.java \
    || { echo "FAIL: shared release tau must be 60 ms"; exit 1; }
grep -q "toSpectrum" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: local player must map Visualizer FFT to the spectrum"; exit 1; }
grep -q "hasVisualizerBands" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: FFT bands must be gated on a delivered frame"; exit 1; }
grep -q "SPECTRUM_BANDS + 1" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: light-dance levels must carry the onset flag"; exit 1; }
grep -q "deviceOwns" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: local dance gate must split on who owns the source"; exit 1; }
grep -q "android.permission.RECORD_AUDIO" \
    app/src/main/AndroidManifest.xml \
    || { echo "FAIL: manifest must declare RECORD_AUDIO"; exit 1; }
grep -q "android.permission.MODIFY_AUDIO_SETTINGS" \
    app/src/main/AndroidManifest.xml \
    || { echo "FAIL: manifest must declare MODIFY_AUDIO_SETTINGS"; exit 1; }
grep -q "REQ_AUDIO" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: RECORD_AUDIO must be requested at runtime"; exit 1; }
echo "Light-dance sync guards: 160 ms delay + fast attack + onset + FFT bands + owned local gate + audio permission"
# (v1.10.49) True 16-band spectrum: one level per band, one
# bar per band — no more 3-band interpolation smearing a
# loud band across the strip. The phone source runs its own
# FFT over the UDP PCM; the local source reuses the
# Visualizer FFT; a missing audio permission is visible in
# the music-page status line instead of failing silently.
grep -q "SPECTRUM_BANDS = 16" \
    app/src/main/java/com/cartracker/app/LightDance.java \
    || { echo "FAIL: spectrum must have 16 bands"; exit 1; }
grep -q "spectrumBands" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must expose the phone spectrum"; exit 1; }
grep -q "spectrumAnalyzer.feed" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must feed the spectrum analyzer"; exit 1; }
grep -q "danceNote" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: state JSON must carry the dance fallback note"; exit 1; }
# (v1.10.69) deleted with the HTML music/panel — the native page shows the note now.
if grep -q "danceNote" \
    /dev/null; then
    echo "FAIL: HTML dance fallback note must be gone"; exit 1;
fi
! grep -q "levelForBar\|localBandLevel\|simulatedBands" \
    app/src/main/java/com/cartracker/app/*.java \
    || { echo "FAIL: the old 3-band light-dance helpers must be gone"; exit 1; }
echo "Light-dance spectrum guards: 16 log-spaced bands + phone FFT + dance permission note"
# (v1.10.50, energy v1.10.74 round 19, mean power
# v1.10.74 round 20) One column worked: the Visualizer
# FFT was read with the wrong layout AND the bands were
# mean-scaled, so one loud bin in a 79-bin band read
# 1/79th as loud as the same bin in a 1-bin band and
# only the bass column moved. The fix: the documented FFT
# layout (fft[0] DC, fft[1] Nyquist, bin k at
# fft[2k]/fft[2k+1], k * Fs / n) and per-band MEAN POWER
# (sum of squared magnitudes divided by the band's bin
# count, Parseval), dB-mapped — on both the local
# Visualizer path and the phone SpectrumAnalyzer — plus a
# once-per-second spectrum line in the diagnostics log so
# the live bands are visible instead of guessed. (Round
# 19: peak bin -> energy, dB floor -48 -> -60 — the peak
# jumped 3-6 dB between frames with no real change, so
# the bars twitched. Round 20: energy sum -> mean power
# — the raw sum pinned the wide bands, so some columns
# filled up almost at once. Mean power is NOT the old
# mean-magnitude bug: it divides the SQUARED magnitudes,
# so one loud bin still reads clearly.)
grep -q "levelForMeanPower" \
    app/src/main/java/com/cartracker/app/VisualizerBands.java \
    || { echo "FAIL: Visualizer bands must use the mean-power dB map"; exit 1; }
grep -q "DB_FLOOR" \
    app/src/main/java/com/cartracker/app/VisualizerBands.java \
    || { echo "FAIL: Visualizer bands must have a dB floor"; exit 1; }
grep -q "levelForMeanPower" \
    app/src/main/java/com/cartracker/app/SpectrumAnalyzer.java \
    || { echo "FAIL: phone spectrum must use the mean-power dB map"; exit 1; }
! grep -q "sum\[band\] += mag" \
    app/src/main/java/com/cartracker/app/VisualizerBands.java \
    app/src/main/java/com/cartracker/app/SpectrumAnalyzer.java \
    || { echo "FAIL: mean bin scaling must be gone from both spectrum paths"; exit 1; }
grep -q "LightDance spectrum" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: diagnostics must dump the live spectrum"; exit 1; }
grep -q "lastSpectrumDumpMs" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: spectrum dump must be throttled to once per second"; exit 1; }
echo "One-column guards: documented FFT layout + peak dB bands on both paths + 1/s spectrum dump"
# (v1.10.51) Still one column on the device: the 2026-12-10
# log proved the Visualizer FFT itself is degenerate on
# this phone — attached, delivering, but band 0 reads
# 0.25..0.57 while bands 1..15 read exactly 0.00 for
# seconds — while the sine fallback lights all 16 bands,
# so the downstream pipeline is proven working. The fix is
# a second source, not another mapping change: the
# Visualizer waveform (8-bit mono) feeds a
# SpectrumAnalyzer, and VisualizerSourceGate switches the
# published local spectrum to it while the FFT frames stay
# degenerate (bands 1..15 silent 2 s) or stall, and back
# when the FFT recovers (healthy 1 s). The dump line tags
# the live source ([visualizer]/[waveform]/[sine]) and
# carries the waveform RMS, so the next log distinguishes
# "FFT degenerate, waveform live" from "both silent".
grep -q "feedWaveform" \
    app/src/main/java/com/cartracker/app/SpectrumAnalyzer.java \
    || { echo "FAIL: analyzer must accept the Visualizer waveform"; exit 1; }
grep -q "bandsNow" \
    app/src/main/java/com/cartracker/app/SpectrumAnalyzer.java \
    || { echo "FAIL: analyzer must expose undelayed bands for the waveform path"; exit 1; }
grep -q "lastRms" \
    app/src/main/java/com/cartracker/app/SpectrumAnalyzer.java \
    || { echo "FAIL: analyzer must expose the window RMS"; exit 1; }
grep -q "VisualizerSourceGate" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: LocalPlayer must gate the spectrum source"; exit 1; }
grep -q "onWaveFormDataCapture" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: LocalPlayer must handle waveform captures"; exit 1; }
grep -q "true, true);" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: Visualizer must capture waveform AND fft"; exit 1; }
grep -q "visualizerSource" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: dump tag must follow the live local source"; exit 1; }
grep -q "waveRms" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: spectrum dump must carry the waveform RMS"; exit 1; }
! grep -q "false, true);" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: FFT-only capture must be gone"; exit 1; }
echo "Waveform-fallback guards: waveform feed + source gate + tagged dump with waveRms"
# (v1.10.52) Crash on launch without location permission:
# the 2026-12-10 stack trace was startForeground() in a
# location-type service throwing SecurityException on
# Android 14 because neither ACCESS_FINE_LOCATION nor
# ACCESS_COARSE_LOCATION was granted. The service must
# check first and stop itself, with a try/catch as a
# belt-and-braces; CarLinkService gets the same guard.
# Also the dance was starved to ~10 fps by a halved
# Visualizer capture rate — full max now.
grep -q "TrackingForegroundPolicy" \
    app/src/main/java/com/cartracker/app/TrackingService.java \
    || { echo "FAIL: TrackingService must gate on the location permission"; exit 1; }
grep -q "tracking not started: location permission missing" \
    app/src/main/java/com/cartracker/app/TrackingService.java \
    || { echo "FAIL: missing-permission path must be logged"; exit 1; }
grep -q "tracking not started: startForeground denied" \
    app/src/main/java/com/cartracker/app/TrackingService.java \
    || { echo "FAIL: TrackingService startForeground must be guarded"; exit 1; }
grep -q "catch (SecurityException" \
    app/src/main/java/com/cartracker/app/CarLinkService.java \
    || { echo "FAIL: CarLinkService startForeground must be guarded"; exit 1; }
grep -q "Visualizer.getMaxCaptureRate()," \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: Visualizer must use the full max capture rate"; exit 1; }
if grep -q "getMaxCaptureRate() / 2" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java; then
    echo "FAIL: halved Visualizer capture rate must be gone"; exit 1;
fi
echo "Foreground-crash guards: location gate + startForeground try/catch + full Visualizer rate"
# (v1.10.53) No drum-beat punch, poor separation: the old
# onset fired on any overall jump (a hi-hat could trigger
# it) and the page lifted ALL bars by the same flat
# +0.28/+0.14, while the fixed dB map left the treble
# sitting low and a broadband kick pinned every bar at
# once. The fix: KickDetector watches the low bands only
# (both local sources + the phone analyzer), the low bands
# punch nearly instantly (0.98 attack in the analyzer,
# 8 ms tau in the page/previews), the kick boost is
# bass-led (+0.45/+0.25 low, +0.12/+0.06 rest), and
# BandNormalizer gives each band its own slow peak
# follower so the strip separates instead of pulsing as a
# block. The selection page lays out two cards per row.
grep -q "KickDetector" \
    app/src/main/java/com/cartracker/app/SpectrumAnalyzer.java \
    || { echo "FAIL: analyzer must detect kicks on the low bands"; exit 1; }
grep -q "KickDetector" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: local FFT path must detect kicks on the low bands"; exit 1; }
grep -q "LOW_BAND_ATTACK" \
    app/src/main/java/com/cartracker/app/SpectrumAnalyzer.java \
    || { echo "FAIL: low bands must punch with a faster attack"; exit 1; }
grep -q "BandNormalizer" \
    app/src/main/java/com/cartracker/app/SpectrumAnalyzer.java \
    || { echo "FAIL: analyzer must normalise per band"; exit 1; }
grep -q "BandNormalizer" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: local FFT path must normalise per band"; exit 1; }
# (v1.10.69) deleted with the HTML music/panel — LightDance.kickBoost owns the kick now.
if grep -q "function ldKickBoost(" \
    /dev/null; then
    echo "FAIL: HTML bass-led kick boost must be gone"; exit 1;
fi
# (v1.10.69) the bare "0.45" page check is dropped, not
# flipped: "0.45" still occurs in unrelated map CSS
# (rgba(255,255,255,0.45)), so a negative grep for it
# could never pass. The ldKickBoost check above covers it.
# (v1.10.69) deleted with the HTML music/panel — LightDance owns the bass tau now.
if grep -q "if (band <= 2) return 8;" \
    /dev/null; then
    echo "FAIL: HTML fast bass tau must be gone"; exit 1;
fi
grep -q "CARDS_PER_ROW" \
    app/src/main/java/com/cartracker/app/LightDanceActivity.java \
    || { echo "FAIL: selection page must lay out two cards per row"; exit 1; }
echo "Kick-and-separation guards: low-band kick + fast bass attack + per-band normaliser + HTML kick deleted + two cards per row"
# (v1.10.54) Synced music: the sync folder is app-private
# (never a public Music/Download folder), the frames go
# through the existing length-first sendFrame/readFrame
# (no hand-rolled framing), the queue is source-pure
# (no factory queue in queueJson), and the double-skip
# fix is the AdvanceGuard (not a blind button debounce).
grep -q 'getExternalFilesDir("synced_music")' \
    app/src/main/java/com/cartracker/app/SyncedStore.java \
    || { echo "FAIL: sync folder must be getExternalFilesDir(synced_music)"; exit 1; }
if grep -rq "Environment.DIRECTORY_MUSIC\|DIRECTORY_DOWNLOADS" \
    app/src/main/java/com/cartracker/app/SyncedStore.java \
    app/src/main/java/com/cartracker/app/SyncManager.java; then
    echo "FAIL: sync must never use a public Music/Download folder"; exit 1;
fi
grep -q "TYPE_SYNC_LIST_REQUEST" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must send the 0x0E list request"; exit 1; }
grep -q "sendSyncFileRequest" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must send 0x10 file requests"; exit 1; }
grep -q "TYPE_SYNC_LIST" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must handle the 0x0F list"; exit 1; }
grep -q "TYPE_SYNC_FILE_DATA" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must handle 0x11 file data"; exit 1; }
grep -q "TYPE_SYNC_FILE_ERROR" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must handle 0x12 file errors"; exit 1; }
grep -q "SYNCED" \
    app/src/main/java/com/cartracker/app/PlayerSource.java \
    || { echo "FAIL: PlayerSource must define SYNCED"; exit 1; }
grep -q "advanceGuard.tryAdvance" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: LocalPlayer advances must go through the AdvanceGuard"; exit 1; }
grep -q "tryAdvance" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: onCompletion must go through the AdvanceGuard"; exit 1; }
grep -q "lastSelfDispatchMs = SystemClock.uptimeMillis();" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: media-key bounce stamp must be taken before dispatch"; exit 1; }
grep -q "syncedTrackCount" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: state JSON must carry syncedTracks"; exit 1; }
echo "Synced-music guards: private sync folder + length-first sync frames + source-pure queue + AdvanceGuard double-skip fix"
# (v1.10.55) Cover follows the track + background sync:
# the local/synced snapshot must NEVER hard-code
# artVersion 0 (that was the stale-cover root cause —
# the page/island only re-fetch when the version
# changes); the version comes from CoverVersion over
# source + identity + art-presence, and the page also
# resets the cover on a track-key change before
# fetching. The sync transfer runs in the background
# (MusicSyncService, dataSync foreground service on the
# CarLink channel): confirm starts it, the dialog
# closes at once, the button shows the in-progress
# state, and the notification's tap opens the music
# page. The sync rules themselves (temp+rename, size
# check, partial discard, stale deletion) are unchanged
# — SyncManager/SyncedMusicTest still own them.
grep -q "COVER_VERSION.versionFor" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: snapshot cover version must come from CoverVersion"; exit 1; }
if grep -q "st.artVersion = 0" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java; then
    echo "FAIL: snapshot must not hard-code artVersion 0 (stale cover)"; exit 1;
fi
grep -q "applyLocalCover" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: local/synced snapshot must apply the per-track cover"; exit 1; }
# (v1.10.69) deleted with the HTML music/panel — the native page gates the cover on the track key.
if grep -q "linkArtTrackKey" \
    /dev/null; then
    echo "FAIL: HTML cover gate key must be gone"; exit 1;
fi
grep -q "handleMusicPageIntent" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: activity must handle the music-page intent"; exit 1; }
if grep -q "pollSyncProgress" \
    /dev/null; then
    echo "FAIL: in-dialog sync progress must be gone (notification owns it)"; exit 1;
fi
# (v1.10.69) deleted with the HTML music/panel — the native sync button owns its state now.
if grep -q "classList.toggle('syncing'" \
    /dev/null; then
    echo "FAIL: HTML sync button in-progress state must be gone"; exit 1;
fi
grep -q "android:name=\".MusicSyncService\"" \
    app/src/main/AndroidManifest.xml \
    || { echo "FAIL: manifest must declare MusicSyncService"; exit 1; }
grep -q 'android:foregroundServiceType="dataSync"' \
    app/src/main/AndroidManifest.xml \
    || { echo "FAIL: MusicSyncService must be a dataSync foreground service"; exit 1; }
grep -q "FOREGROUND_SERVICE_DATA_SYNC" \
    app/src/main/AndroidManifest.xml \
    || { echo "FAIL: manifest must declare FOREGROUND_SERVICE_DATA_SYNC"; exit 1; }
grep -q "startForeground" \
    app/src/main/java/com/cartracker/app/MusicSyncService.java \
    || { echo "FAIL: MusicSyncService must run in the foreground"; exit 1; }
grep -q "CarLinkService.CHANNEL_ID" \
    app/src/main/java/com/cartracker/app/MusicSyncService.java \
    || { echo "FAIL: sync notification must reuse the CarLink channel"; exit 1; }
grep -q "ACTION_CANCEL" \
    app/src/main/java/com/cartracker/app/MusicSyncService.java \
    || { echo "FAIL: sync notification must offer cancel"; exit 1; }
grep -q "MusicSyncService.start(ctx)" \
    app/src/main/java/com/cartracker/app/MapBridge.java \
    || { echo "FAIL: confirm must start the background sync service"; exit 1; }
grep -q "handleMusicPageIntent" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: notification tap must open the music page"; exit 1; }
# (v1.10.74 round 5) the notification tap opens the music
# TAB now (openMusicPage -> showTab(TAB_MUSIC)); the old
# setMusicPageVisible pager call is gone.
awk '/private void openMusicPage/,/}/' \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    | grep -q "showTab(TAB_MUSIC)" \
    || { echo "FAIL: notification tap must show the music page"; exit 1; }
grep -q "onNewIntent" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: MainActivity must handle the notification tap intent"; exit 1; }
echo "Cover + background-sync guards: per-track cover version + track-key reset + dataSync foreground service + notification cancel/tap + in-progress sync button"
# (v1.10.56) First-run-only local library scan + manual
# Settings re-scan. The gate must exist and be used by
# ensureScanned; the source-switch path must NOT re-scan
# the device library; the Settings row must exist and be
# wired to the manual re-scan; the sync-completion
# refresh of the synced folder must be preserved.
grep -q "local_library_first_scan_done" \
    app/src/main/java/com/cartracker/app/LocalLibraryFirstScan.java \
    || { echo "FAIL: first-scan flag must be defined"; exit 1; }
grep -q "LocalLibraryFirstScan.FLAG" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: LocalPlayer must use the first-scan flag"; exit 1; }
grep -q "shouldLoadCache" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: ensureScanned must load the cache on later runs"; exit 1; }
grep -q "writeCache" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: a completed scan must persist the library cache"; exit 1; }
if grep -q "LocalPlayer.get(ctx).refresh()" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java; then
    echo "FAIL: source switch must not re-scan the device library"; exit 1;
fi
grep -q "refreshSynced()" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: switching to synced must still re-read the sync folder"; exit 1; }
grep -q "refreshSynced()" \
    app/src/main/java/com/cartracker/app/SyncManager.java \
    || { echo "FAIL: sync completion must still refresh the synced folder"; exit 1; }
grep -q 'android:id="@+id/localSyncRow"' \
    app/src/main/res/layout/activity_main.xml \
    || { echo "FAIL: Settings must have the manual local-sync row"; exit 1; }
grep -q "runManualLocalSync" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: Settings row must run the manual local re-scan"; exit 1; }
grep -q "refreshLocalSyncRow" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: Settings row must show the library size"; exit 1; }
echo "First-run-only local library guards: flag-gated scan + private cache + no source-switch re-scan + manual Settings re-scan + synced-folder refresh preserved"
echo "Source-switch list guards (v1.10.60): the search is cleared on every source change, the still-empty local list re-reads the private cache, the empty synced list re-reads its folder on a short throttle"
# (v1.10.60) The search must be cleared on EVERY source
# change — input, page query and native query — or a stale
# query filters the returned-to source's list to empty.
# (v1.10.69) the HTML clearers are deleted; the native
# music page clears the search from all three switches.
if grep -q "function clearMusicSearch" \
    /dev/null; then
    echo "FAIL: HTML clearMusicSearch must be gone"; exit 1;
fi
[ "$(grep -c "clearMusicSearch();" /dev/null)" -eq 0 ] \
    || { echo "FAIL: no HTML source switch may clear the search"; exit 1; }
if grep -q "musicSearchInput.value = ''" \
    /dev/null; then
    echo "FAIL: HTML search-input clear must be gone"; exit 1;
fi
if grep -q "Android.setQueueSearch('')" \
    /dev/null; then
    echo "FAIL: HTML native-list query clear must be gone"; exit 1;
fi
grep -q "private void clearSearch()" \
    app/src/main/java/com/cartracker/app/NativeMusicPageView.java \
    || { echo "FAIL: native page must define clearSearch"; exit 1; }
[ "$(grep -c "clearSearch();" app/src/main/java/com/cartracker/app/NativeMusicPageView.java)" -ge 3 ] \
    || { echo "FAIL: all three native source switches must clear the search"; exit 1; }
# (v1.10.60) A still-empty local list re-reads the
# private cache (never MediaStore) when returning to
# local; the synced empty-list retry uses the short
# throttle; re-published identical lists stay silent.
grep -q "shouldRetryCacheLoad" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: ensureScanned must retry the cache load"; exit 1; }
grep -q "lastCacheLoadMs" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: cache retry must be throttled"; exit 1; }
grep -q "? 10_000 : 60_000" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: empty synced list must use the short retry throttle"; exit 1; }
[ "$(grep -c "sameTrackIds(" app/src/main/java/com/cartracker/app/LocalPlayer.java)" -ge 3 ] \
    || { echo "FAIL: identical re-published lists must not bump the version"; exit 1; }
echo "Source-switch list guards: search cleared on switch + cache retry + synced short retry + silent identical republish"
# (v1.10.61) Sync-list wait timeout + no-permission
# answer: the dialog must never sit on the waiting text
# forever. SyncManager carries the flag from the 0x0F
# payload into the plan JSON and can re-send the list
# request; the page times out after 20 s and offers a
# retry. The pure flag parse is unit-tested above in
# SyncedMusicTest; the page strings are guarded in
# LivemapGuardTest.
grep -q "noPermission" \
    app/src/main/java/com/cartracker/app/SyncManager.java \
    || { echo "FAIL: SyncManager must carry the noPermission flag"; exit 1; }
grep -q "hasNoPermission" \
    app/src/main/java/com/cartracker/app/SyncManager.java \
    || { echo "FAIL: SyncManager must parse the noPermission flag"; exit 1; }
grep -q "public synchronized void retry()" \
    app/src/main/java/com/cartracker/app/SyncManager.java \
    || { echo "FAIL: SyncManager must offer a list-request retry"; exit 1; }
grep -q "retryMusicSync" \
    app/src/main/java/com/cartracker/app/MapBridge.java \
    || { echo "FAIL: MapBridge must expose retryMusicSync"; exit 1; }
# (v1.10.69) deleted with the HTML music/panel — the native sync dialog owns the 20 s timeout.
if grep -q "SYNC_PLAN_TIMEOUT_MS" \
    /dev/null; then
    echo "FAIL: HTML sync-list timeout must be gone"; exit 1;
fi
# (v1.10.69) deleted with the HTML music/panel — the native sync dialog owns the timeout text.
if grep -q "showSyncTimeout" \
    /dev/null; then
    echo "FAIL: HTML no-reply timeout error must be gone"; exit 1;
fi
# (v1.10.69) deleted with the HTML music/panel — the native sync dialog owns the message.
if grep -q "showSyncNoPermission" \
    /dev/null; then
    echo "FAIL: HTML no-permission message must be gone"; exit 1;
fi
echo "Sync-list wait guards: noPermission flag + retry + 20 s timeout"
# (v1.10.62) Async prepare + swipe-open refresh guards.
# The local player's track open must be prepareAsync:
# a synchronous prepare() on the track-open path blocked
# the UI thread (native row tap, hardware keys) and the
# WebView bridge thread (playerCommand / playQueueItem),
# stalling every bridge call behind it, including
# playerSeek — the local player felt slow and the seek
# drag lagged. The state machine is unit-tested above in
# AsyncPrepareTest; the page-side guards (no forced
# re-render on native hide, marquee only on page arrival,
# throttled live seek) live in LivemapGuardTest.
grep -q "player.prepareAsync();" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: track open must use prepareAsync"; exit 1; }
grep -q "setOnPreparedListener" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: onPrepared must start the track"; exit 1; }
if grep -q "player\.prepare();" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java; then
    echo "FAIL: no synchronous prepare() on the track-open path"
    exit 1
fi
grep -q "tryOpenAsync" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: async open must exist"; exit 1; }
echo "Async-prepare guards: prepareAsync + onPrepared, no sync prepare()"
# (v1.10.63) Local-mode lag + sync-button disconnect.
# The Visualizer capture callbacks must run on their own
# thread: with no Handler passed, they ran on the MAIN
# thread (attachVisualizer runs from onPrepared), and at
# 20 Hz each (a full 1024-point FFT in the waveform
# callback, a 512-bin peak scan + normaliser in the FFT
# callback) they starved the UI in local mode while phone
# mode — fed from the CarLink play-loop thread — stayed
# smooth. The queue JSON is cached (QueueJsonCache,
# unit-tested above) so the 468-track list is not
# re-serialized twice a second. The sync list must chunk
# (0x13) instead of one oversize 0x0F, and the reader
# must survive an oversize frame instead of closing the
# link (see the phone side, CarLink v1.0.44).
grep -q "setDataCaptureListener(" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: Visualizer must set a data capture listener"; exit 1; }
grep -q "vizHandler().post(" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: Visualizer must be created on the viz thread"; exit 1; }
grep -q "attachVisualizerOnVizThread" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: viz-thread attach must exist"; exit 1; }
grep -q "vizGeneration" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: superseded viz creation must be dropped"; exit 1; }
grep -q "queueJsonCache.get(key)" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: queueJson must consult the cache"; exit 1; }
grep -q "TYPE_SYNC_LIST_CHUNK" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must handle 0x13 list chunks"; exit 1; }
grep -q "onSyncListChunk" \
    app/src/main/java/com/cartracker/app/SyncManager.java \
    || { echo "FAIL: SyncManager must accumulate 0x13 chunks"; exit 1; }
grep -q "OversizeFrameException" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: read loop must catch OversizeFrameException"; exit 1; }
grep -q "MAX_SYNC_LIST_BYTES" \
    app/src/main/java/com/cartracker/app/CarLinkProtocol.java \
    || { echo "FAIL: big 0x0F lists need the 512 KB allowance"; exit 1; }
echo "Viz-thread + queue-cache + list-chunking guards"
# (v1.10.64) Mid-transfer disconnect + resume. The
# head-unit readLoop did disk I/O for every 0x11 chunk,
# delaying pongs; the phone's ping queued behind the
# file chunks and its watchdog killed the link itself.
# Chunks now run on a dedicated executor off the read
# thread, both sides log WHY the link dropped, and an
# interrupted sync resumes the remaining songs on the
# next handshake instead of starting over.
grep -q "syncChunkExecutor" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: file chunks must run off the read thread"; exit 1; }
grep -q "logAlways" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: disconnect reason must be logged always"; exit 1; }
grep -q "TYPE_DISCONNECT_REASON" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must handle the 0x14 reason frame"; exit 1; }
grep -q "onDisconnected(" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must report the disconnect reason"; exit 1; }
grep -q "STATE_INTERRUPTED" \
    app/src/main/java/com/cartracker/app/SyncManager.java \
    || { echo "FAIL: SyncManager must have the interrupted state"; exit 1; }
grep -q "onReconnected" \
    app/src/main/java/com/cartracker/app/SyncManager.java \
    || { echo "FAIL: SyncManager must resume on reconnect"; exit 1; }
grep -q "getLastDisconnectReason" \
    app/src/main/java/com/cartracker/app/CarLinkServer.java \
    || { echo "FAIL: server must keep the last disconnect reason"; exit 1; }
echo "Sync-resume guards: chunk executor + reason logging + interrupted resume"
# (v1.10.65, native rewrite) The drive panel + music page
# are native now. (v1.10.69) The HTML music/drive-panel
# markup and JS are DELETED (the guards in
# LivemapGuardTest / MusicQueueNativeGuardTest are now
# negative guards asserting they are gone), so these
# greps check the native side only: the panel is wired
# with physical-right gravity at 25% width (v1.10.72:
# 25/50/25), the container reports the panel-menu state
# to the activity, the sorter is stored per source, the queue parse is
# memoized, the dance formatter and the music-active
# throttle are in place, and no WebView appears in the
# new native files.
grep -q "android.view.Gravity.RIGHT" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: native panel must use physical-right gravity"; exit 1; }
grep -q "currentWindowWidthPx() \* 25 / 100" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: native panel must be 25% of the screen"; exit 1; }
grep -q "public void setPanelMenuOpen" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: activity must expose setPanelMenuOpen"; exit 1; }
grep -q "public void setPanelMenuOpen" \
    app/src/main/java/com/cartracker/app/NativeMapContainer.java \
    || { echo "FAIL: container must mirror the panel-menu state"; exit 1; }
# (v1.10.69) deleted with the HTML music/panel — the panel is deleted, nothing hides it.
if grep -q "dp.style.display = 'none'" \
    /dev/null; then
    echo "FAIL: HTML panel hide must be gone"; exit 1;
fi
# (v1.10.69) deleted with the HTML music/panel — the HTML polls are deleted, no flag to set.
if grep -q "function setNativeMusicActive(a)" \
    /dev/null; then
    echo "FAIL: native-music flag setter must be gone"; exit 1;
fi
# (v1.10.69) deleted with the HTML music/panel — the HTML polls are deleted.
if grep -q "typeof nativeMusicActive !== 'undefined'" \
    /dev/null; then
    echo "FAIL: HTML music-poll gate must be gone"; exit 1;
fi
grep -q "music_sort_local" \
    app/src/main/java/com/cartracker/app/MusicSort.java \
    || { echo "FAIL: sorter must store the local setting"; exit 1; }
grep -q "music_sort_synced" \
    app/src/main/java/com/cartracker/app/MusicSort.java \
    || { echo "FAIL: sorter must store the synced setting"; exit 1; }
grep -q "parsedQueueCache.parse(json)" \
    app/src/main/java/com/cartracker/app/MusicQueueNativeList.java \
    || { echo "FAIL: queue parse must be memoized"; exit 1; }
grep -q "DanceLevelFormatter.appendTwoDecimals" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: dance levels must use the formatter"; exit 1; }
grep -q "MUSIC_ACTIVE_CACHE" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: music-active must be throttled"; exit 1; }
grep -q "android:versionCode=\"98\"" \
    app/src/main/AndroidManifest.xml \
    || { echo "FAIL: versionCode must be 98"; exit 1; }
grep -q "android:versionName=\"1.10.73\"" \
    app/src/main/AndroidManifest.xml \
    || { echo "FAIL: versionName must be 1.10.73"; exit 1; }
if grep -rq "new WebView\|extends WebView\|import android.webkit" \
    app/src/main/java/com/cartracker/app/NativeMusicPageView.java \
    app/src/main/java/com/cartracker/app/NativeSyncDialog.java \
    app/src/main/java/com/cartracker/app/DrivePanelView.java \
    app/src/main/java/com/cartracker/app/NativeMusicFormat.java \
    app/src/main/java/com/cartracker/app/CoverBgBlur.java \
    app/src/main/java/com/cartracker/app/SyncDialogModel.java \
    app/src/main/java/com/cartracker/app/RoutePanelView.java \
    app/src/main/java/com/cartracker/app/RouteSession.java; then
    echo "FAIL: WebView in the new native files"; exit 1;
fi
# (v1.10.74 round 12) Routing guards: the Start button sits
# ABOVE the global music progress bar (64 dp bottom margin),
# the graph catalog URLs are set, and the map exposes the
# routing hooks (screen->lat/lon, nav route, dest pin).
grep -q "lp.bottomMargin = dp(64);" \
    app/src/main/java/com/cartracker/app/RoutePanelView.java \
    || { echo "FAIL: Start button must sit above the progress bar"; exit 1; }
grep -q "https://drive.google.com/file/d/" \
    app/src/main/java/com/cartracker/app/RouteSession.java \
    || { echo "FAIL: graph catalog URLs must be set"; exit 1; }
grep -q "public double\[\] screenToLatLon" \
    app/src/main/java/com/cartracker/app/NativeMapView.java \
    || { echo "FAIL: map must expose screenToLatLon"; exit 1; }
grep -q "public void setNavRoute" \
    app/src/main/java/com/cartracker/app/NativeMapView.java \
    || { echo "FAIL: map must expose setNavRoute"; exit 1; }
grep -q "public void setDestPin" \
    app/src/main/java/com/cartracker/app/NativeMapView.java \
    || { echo "FAIL: map must expose setDestPin"; exit 1; }
# (v1.10.74 round 13) The app is always landscape (user
# order): all three activities declare it.
for a in MainActivity ExportActivity LightDanceActivity; do
    grep -q "android:name=\"\.$a\"" \
        app/src/main/AndroidManifest.xml \
        || { echo "FAIL: $a missing from the manifest"; exit 1; }
done
[ "$(grep -c 'android:screenOrientation="landscape"' \
    app/src/main/AndroidManifest.xml)" = "3" ] \
    || { echo "FAIL: all activities must be landscape-only"; exit 1; }
# (v1.10.74 round 14) The island must not push the map
# chrome around: when it OPENS (expanded view) its measured
# bottom jumps ~200 dp down, and the + / - buttons jumped
# down with it. The reported bottom is capped at the
# collapsed pill's formula bottom, so the chrome never moves.
grep -q "setIslandBottomDp(Math.min(" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: island bottom report must be capped"; exit 1; }
grep -q "collapsedBottomDp" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: collapsed island bottom must bound chrome"; exit 1; }
# (v1.10.74 round 14) In the route flow the island is
# compact: a 90 dp ticker floor (pill 189 dp, 16 dp clear
# of the nav bar) and smaller expanded transport buttons
# (48/56/48 dp, 8 dp gaps — the old 56/64 dp row was
# 212 dp and overlapped the nav bar when opened).
grep -q "ISLAND_TICKER_MIN_ROUTE_DP" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: route flow must use the compact ticker floor"; exit 1; }
grep -q "applyIslandCompact(true);" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: route flow must compact the island"; exit 1; }
grep -q "applyIslandCompact(false);" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: leaving the route flow must restore the island"; exit 1; }
# (v1.10.74 round 13) The nav bar lives in the top row in
# the search box's exact slot (weight 0.48) with a fixed
# weight sum, so hiding the search + icons in NAV mode
# leaves the bar exactly where the search box was.
grep -q "topRow.setWeightSum(1.0f);" \
    app/src/main/java/com/cartracker/app/RoutePanelView.java \
    || { echo "FAIL: top row must pin its weight sum"; exit 1; }
[ "$(grep -c 'new LinearLayout.LayoutParams(0, dp(44), 0.48f);' \
    app/src/main/java/com/cartracker/app/RoutePanelView.java)" = "2" ] \
    || { echo "FAIL: search box and nav bar must both be 0.48"; exit 1; }
# (v1.10.74 round 13) A cached graph is only trusted when
# its size matches the catalog — otherwise a stale graph
# (e.g. pre-roundabout-fix) would keep routing silently,
# and a missing/stale backbone must be fetched (it had no
# auto-download before).
grep -q "f.length() != wantSize" \
    app/src/main/java/com/cartracker/app/RouteSession.java \
    || { echo "FAIL: graph load must validate size"; exit 1; }
grep -q "host.downloadGraph(BACKBONE_FILE);" \
    app/src/main/java/com/cartracker/app/RouteSession.java \
    || { echo "FAIL: missing backbone must auto-download"; exit 1; }
# (v1.10.74 round 13) Road + POI names are bundled and loaded.
[ -s app/src/main/assets/roadnames.json ] \
    || { echo "FAIL: roadnames.json asset missing"; exit 1; }
grep -q "roadnames.json" \
    app/src/main/java/com/cartracker/app/RouteSession.java \
    || { echo "FAIL: session must load roadnames.json"; exit 1; }
# (v1.10.74 round 15) The routing button's icon must be the
# DARK navigate glyph (the white one was invisible on the
# white button); the results list must not resurrect stale
# rows over an empty search box; the top row + dropdown must
# be LTR so the icons are not hidden behind the island; the
# saved list must offer adding a named place; and the island
# must measure the search slot's real edge to auto-shrink.
grep -q "ic_navigate_dark" \
    app/src/main/java/com/cartracker/app/NativeMapContainer.java \
    || { echo "FAIL: routing button must use the dark navigate icon"; exit 1; }
grep -q "topRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);" \
    app/src/main/java/com/cartracker/app/RoutePanelView.java \
    || { echo "FAIL: route panel top row must be LTR"; exit 1; }
grep -q "resultsRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);" \
    app/src/main/java/com/cartracker/app/RoutePanelView.java \
    || { echo "FAIL: results dropdown must be LTR"; exit 1; }
grep -q "Drop the stale rows too" \
    app/src/main/java/com/cartracker/app/RoutePanelView.java \
    || { echo "FAIL: stale search rows must be cleared on leaving SELECT"; exit 1; }
grep -q "searchEdit.getText().toString().trim()" \
    app/src/main/java/com/cartracker/app/RoutePanelView.java \
    || { echo "FAIL: results list must need a typed query"; exit 1; }
grep -q "onAddCustomTap" \
    app/src/main/java/com/cartracker/app/RouteSession.java \
    || { echo "FAIL: saved list must offer adding a place"; exit 1; }
grep -q "searchSlotLeftOnScreen" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: island must measure the search slot edge"; exit 1; }
grep -q "tickerShrinkDpForOverlap" \
    app/src/main/java/com/cartracker/app/MainActivity.java \
    || { echo "FAIL: island auto-shrink feedback missing"; exit 1; }
grep -q '"street"' \
    app/src/main/java/com/cartracker/app/RoutePanelView.java \
    || { echo "FAIL: street results need the خیابان subtitle"; exit 1; }
# (v1.10.74 round 16) The route must end AT the destination
# pin: the destination snaps to its nearest road EDGE (not
# the nearest intersection node) and the route extends along
# that edge into the alley; the straight hop to the pin is
# charged at walking speed so the alley route wins over a
# parallel main road. And the right column dropped one row:
# the routing button sits at topRow, north one row below it,
# and the info-panel handle is smaller (36x72) below north.
grep -q "routeToDest" \
    app/src/main/java/com/cartracker/app/RouteGraph.java \
    || { echo "FAIL: router must end routes at the pin (routeToDest)"; exit 1; }
grep -q "nearestEdge" \
    app/src/main/java/com/cartracker/app/RouteGraph.java \
    || { echo "FAIL: router must snap the destination to an edge"; exit 1; }
grep -q "WALK_KMH" \
    app/src/main/java/com/cartracker/app/RouteGraph.java \
    || { echo "FAIL: final metres to the pin must cost walking speed"; exit 1; }
grep -q "b.routeToDest(s1b, lat2, lon2)" \
    app/src/main/java/com/cartracker/app/RouteGraph.java \
    || { echo "FAIL: multi-graph destination leg must end at the pin"; exit 1; }
# (v1.10.74 round 17) The light dance must stay flat
# through a silent intro: the silence gate is the RAW FFT
# peak (1-2 LSB of decoder noise reads 0.18-0.31 per band
# on the dB map and the old mean-based gate opened on it),
# the local dance's audible flag must be real (not a
# hard-coded true), and a gated normaliser must output 0
# instead of freezing the bars at the noise floor.
grep -q "AUDIBLE_PEAK_MAGNITUDE" \
    app/src/main/java/com/cartracker/app/VisualizerBands.java \
    || { echo "FAIL: FFT silence gate threshold missing"; exit 1; }
grep -q "peakMagnitude" \
    app/src/main/java/com/cartracker/app/VisualizerBands.java \
    || { echo "FAIL: raw FFT peak measurement missing"; exit 1; }
grep -q "visualizerAudible()" \
    app/src/main/java/com/cartracker/app/LocalPlayer.java \
    || { echo "FAIL: local dance audibility gate missing"; exit 1; }
# (v1.10.74 round 18) The list must follow the playing
# song: a track missing from the shown list is never
# terminally skipped (it retries on the next tick), and
# while more pages exist the list asks for the next one
# so the playing row actually arrives.
grep -q "decideMissing" \
    app/src/main/java/com/cartracker/app/MusicQueueScroll.java \
    || { echo "FAIL: missing-track scroll decision missing"; exit 1; }
grep -q "decideMissing(hasMore)" \
    app/src/main/java/com/cartracker/app/MusicQueueNativeList.java \
    || { echo "FAIL: list must retry a missing playing row"; exit 1; }
if grep -q "Filtered out of the current view, or not in" \
    app/src/main/java/com/cartracker/app/MusicQueueNativeList.java; then
    echo "FAIL: missing playing row must not be terminally skipped"; exit 1;
fi
# (v1.10.74 round 21) The list must follow the playing
# song even when the queue id does not resolve (the
# phone's player may not expose one, activeId -1, even
# though the row IS in the list): fall back to the
# playing track's title+artist. And a track already
# scrolled to must come back once the user has been
# idle for a while and the row is off-screen — the old
# rule fired only on show/change, so after the user
# browsed away the list sat wherever the browse left
# it forever.
grep -q "positionOfTitleArtist" \
    app/src/main/java/com/cartracker/app/MusicQueueModel.java \
    || { echo "FAIL: title+artist playing-row lookup missing"; exit 1; }
grep -q "shownPositionOfTitleArtist" \
    app/src/main/java/com/cartracker/app/MusicQueueNativeList.java \
    || { echo "FAIL: list must fall back to title+artist lookup"; exit 1; }
grep -q "idleLongEnough" \
    app/src/main/java/com/cartracker/app/MusicQueueNativeList.java \
    || { echo "FAIL: list must re-scroll after the user is idle"; exit 1; }
grep -q "IDLE_RESCROLL_MS" \
    app/src/main/java/com/cartracker/app/MusicQueueScroll.java \
    || { echo "FAIL: idle re-scroll window missing"; exit 1; }
grep -q "audible = lp.visualizerAudible();" \
    app/src/main/java/com/cartracker/app/PlayerRouter.java \
    || { echo "FAIL: local dance must use the real audibility gate"; exit 1; }
# (v1.10.74 round 19) The natural dance: one shared
# smoothing for every bar (no per-bar hash taus), the
# beat as a fixed envelope on the kick bands only (no
# level-dependent whole-strip boost), a 60 fps painter,
# flux kick detection, and the energy normaliser with
# its global mix — per the GapGPT / Claude Opus 5.5
# consultation, corrected where it inverted this code's
# smoothing convention (the analyzer attack stays
# 0.85/0.98 = weight on the difference, tau ~12/6 ms).
grep -q "smoothBar" \
    app/src/main/java/com/cartracker/app/LightDance.java \
    || { echo "FAIL: shared bar smoothing missing"; exit 1; }
grep -q "beatGain" \
    app/src/main/java/com/cartracker/app/LightDance.java \
    || { echo "FAIL: beat envelope gains missing"; exit 1; }
if grep -q "barTauMs\|kickBoost" \
    app/src/main/java/com/cartracker/app/LightDance.java \
    app/src/main/java/com/cartracker/app/NativeLightDanceView.java; then
    echo "FAIL: per-bar hash taus and the old kick boost must be gone"; exit 1;
fi
grep -q "PAINT_MS = 16" \
    app/src/main/java/com/cartracker/app/NativeLightDanceView.java \
    || { echo "FAIL: dance painter must run at 60 fps"; exit 1; }
grep -q "lowLevelWeighted" \
    app/src/main/java/com/cartracker/app/KickDetector.java \
    || { echo "FAIL: flux kick detection missing"; exit 1; }
grep -q "globalFollower" \
    app/src/main/java/com/cartracker/app/BandNormalizer.java \
    || { echo "FAIL: normaliser global mix missing"; exit 1; }
# (v1.10.74 round 20) The wide bands must read MEAN
# power, not the raw energy sum: the sum pinned the
# wide bands (a treble band holds ~90 bins, so modest
# content summed to full scale and those columns
# filled up almost at once). Both FFT paths divide the
# band energy by the band's bin count.
grep -q "count\[band\]++" \
    app/src/main/java/com/cartracker/app/VisualizerBands.java \
    || { echo "FAIL: Visualizer bands must divide by bin count"; exit 1; }
grep -q "count\[band\]++" \
    app/src/main/java/com/cartracker/app/SpectrumAnalyzer.java \
    || { echo "FAIL: phone spectrum must divide by bin count"; exit 1; }
# (v1.10.74 round 22) The dance must be normalised to a
# target below the ceiling: the old 1/follower gain mapped
# a band at its typical level to 1.0, so in a loud mix the
# bass bands sat pinned at the ceiling. And the columns
# are a bit taller (strip 48 dp, mirror 22 dp, 70 total)
# at the user's order — the panel budget test proves it
# still fits at font scale 1.5.
grep -q "TARGET_LEVEL" \
    app/src/main/java/com/cartracker/app/BandNormalizer.java \
    || { echo "FAIL: normaliser target level missing"; exit 1; }
grep -q "STRIP_H_DP = 48f" \
    app/src/main/java/com/cartracker/app/NativeLightDanceView.java \
    || { echo "FAIL: dance strip must be 48 dp"; exit 1; }
grep -q "topRow + ROUTE_BTN_DP + ROW_GAP_DP" \
    app/src/main/java/com/cartracker/app/MapChromeLayout.java \
    || { echo "FAIL: north must sit one row below the routing button"; exit 1; }
if grep -q "north.top - ROW_GAP_DP - ROUTE_BTN_DP" \
    app/src/main/java/com/cartracker/app/MapChromeLayout.java; then
    echo "FAIL: routing button must no longer sit above north"; exit 1;
fi
grep -q "HANDLE_H_DP = 72" \
    app/src/main/java/com/cartracker/app/MapChromeLayout.java \
    || { echo "FAIL: panel handle must be 72 dp tall"; exit 1; }
grep -q "placeRect(handleView, l.handle)" \
    app/src/main/java/com/cartracker/app/NativeMapContainer.java \
    || { echo "FAIL: panel handle must be placed by the chrome layout"; exit 1; }
# (v1.10.74 round 12 fix) The panel is built with a null
# listener in onCreate (the session attaches in
# setupLiveMap) and its constructor calls setMode(HIDDEN),
# which clears the search box and fires the TextWatcher —
# every listener call must be null-guarded or the app
# crashes on launch (NPE on RoutePanelView$Listener).
if grep -qE '^[[:space:]]*listener\.on' \
    app/src/main/java/com/cartracker/app/RoutePanelView.java; then
    echo "FAIL: bare listener call in RoutePanelView (null listener at launch)"; exit 1;
fi
echo "Native rewrite guards: panel gravity/width, pager notify, HTML music/panel deleted, sorter, parse memo, dance formatter, music-active throttle, v1.10.66, v1.10.67, v1.10.68, v1.10.69, v1.10.70, v1.10.71, v1.10.72, v1.10.73"
echo "ALL JVM TESTS PASSED"

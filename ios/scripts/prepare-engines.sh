set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/archives build/PlayerLicenses
python3 scripts/prepare-python.py
work=$(mktemp -d "$PWD/build/prepare.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
fetch() {
    local target="build/archives/$1"
    local digest="$2"
    local url="$3"
    if ! test -f "$target" || ! echo "$digest  $target" | shasum -a 256 -c -; then
        curl -fsSL --proto '=https' --proto-redir '=https' --retry 3 --max-time 300 "$url" -o "$work/$1"
        echo "$digest  $work/$1" | shasum -a 256 -c -
        mv "$work/$1" "$target"
    fi
}
fetch ijk.zip 7891ddc153f091a4236cf96b19a760a7526a25307b5a4004f96c91eed2f29f8f https://github.com/debugly/ijkplayer/releases/download/k0.8.9-beta-260910182439/IJKMediaFramework.zip
fetch mpv.tar.gz 8d9068dd553b39f07ed9efe67f9acd212e7f7cebaba1caa39320e99ef85757a9 https://github.com/media-kit/libmpv-darwin-build/releases/download/v0.7.3/libmpv-xcframeworks_v0.7.3_ios-universal-video-full.tar.gz
fetch vlc.tar.xz a76f7a6cfcde4209b56f943e6e18400659d8a7a93ff482f8b1d059468d11e6be https://download.videolan.org/cocoapods/prod/MobileVLCKit-3.7.5-a213fd11-6de05adc.tar.xz
mkdir "$work/engines"
unzip -qo build/archives/ijk.zip -d "$work"
tar -xzf build/archives/mpv.tar.gz -C "$work"
tar -xf build/archives/vlc.tar.xz -C "$work"
mv "$work/IJKMediaFramework.xcframework" "$work/MobileVLCKit-binary/MobileVLCKit.xcframework" "$work"/libmpv-xcframeworks_*/*.xcframework "$work/engines/"
for name in IJKMediaFramework MobileVLCKit Mpv; do
    test -f "$work/engines/$name.xcframework/Info.plist"
done
cp "$work/LICENSE" build/PlayerLicenses/IJK-LGPL-3.0.txt
cp "$work/MobileVLCKit-binary/COPYING.txt" build/PlayerLicenses/VLC-LGPL-2.1.txt
cp ../LICENSE build/PlayerLicenses/GPL-3.0.txt
cp docs/SwiftSoup-LICENSE.txt build/PlayerLicenses/SwiftSoup-LICENSE.txt
cp docs/PLAYERS.md build/PlayerLicenses/Players.txt
cp docs/PLAYER-NOTICES.txt build/PlayerLicenses/ThirdPartyNotices.txt
if test -d build/engines; then mv build/engines "$work/previous"; fi
mv "$work/engines" build/engines

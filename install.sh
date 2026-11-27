#!/bin/sh
# 编译并安装「水韵」到 ~/.local（不需要 root）
set -e
cd "$(dirname "$0")"
cargo build --release
APPS="$HOME/.local/share/applications"
install -Dm755 target/release/shuiyun "$HOME/.local/bin/shuiyun"
install -Dm644 data/io.github.shuiyun.desktop "$APPS/io.github.shuiyun.desktop"
install -Dm644 data/icons/io.github.shuiyun.svg "$HOME/.local/share/icons/hicolor/scalable/apps/io.github.shuiyun.svg"
sed -i "s|^Exec=.*|Exec=$HOME/.local/bin/shuiyun|" "$APPS/io.github.shuiyun.desktop"
# 改名前的旧版本（QQ 音乐 (Rust)）
rm -f "$HOME/.local/bin/qqmusic-rust" "$APPS/io.github.qqmusic_rust.desktop"
update-desktop-database "$APPS" 2>/dev/null || true
gtk-update-icon-cache -f -t "$HOME/.local/share/icons/hicolor" 2>/dev/null || true
echo "已安装：$HOME/.local/bin/shuiyun"

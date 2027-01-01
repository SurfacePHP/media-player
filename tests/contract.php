<?php

declare(strict_types=1);

use Surface\MediaPlayer\MediaPlayer;

require ($argv[1] ?? dirname(__DIR__) . '/vendor/autoload.php');
require_once dirname(__DIR__) . '/src/MediaPlayer.php';

function surface_native_call(string $plugin, string $op, string $payload): string
{
    global $calls;
    if ($plugin !== 'media_player' || $op === 'poll') {
        throw new LogicException('Unexpected route');
    }
    $calls[] = [$op, json_decode($payload, true, flags: JSON_THROW_ON_ERROR)];
    if ($op === 'status') {
        return '{"ok":true,"value":{"playing":false,"failed":false,"milliseconds":15}}';
    }
    return '{"ok":true,"value":null}';
}

$calls = [];
foreach (['file:///etc/passwd', 'http://localhost', 'https://user@example.org/a',
    'https://example.org:0', "https://example.org/a\n", "https://example.org/\\b",
    'https://example.org/' . str_repeat('x', 4096)] as $invalid) {
    try {
        MediaPlayer::play($invalid);
        throw new LogicException('Invalid address accepted');
    } catch (InvalidArgumentException) {
    }
}
try {
    MediaPlayer::seek(-1);
    throw new LogicException('Invalid position accepted');
} catch (InvalidArgumentException) {
}
$url = 'https://example.org/live.m3u8';
MediaPlayer::play($url, video: true);
MediaPlayer::pause();
MediaPlayer::seek(15);
if (MediaPlayer::status()->result() !== ['playing' => false, 'failed' => false, 'milliseconds' => 15]) {
    throw new LogicException('Playback status lost');
}
MediaPlayer::resume();
MediaPlayer::stop();
if ($calls !== [['play', ['url' => $url, 'video' => true]], ['pause', []], ['seek', ['milliseconds' => 15]],
    ['status', []], ['resume', []], ['stop', []]]) {
    throw new LogicException('Unexpected playback command');
}

echo "MediaPlayer contract passed\n";

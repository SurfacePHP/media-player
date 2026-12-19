<?php

declare(strict_types=1);

use Surface\MediaPlayer\MediaPlayer;

require ($argv[1] ?? dirname(__DIR__) . '/vendor/autoload.php');
require_once dirname(__DIR__) . '/src/MediaPlayer.php';

function surface_native_call(string $plugin, string $op, string $payload): string
{
    if ($plugin !== 'media_player' || $op === 'poll') {
        throw new LogicException('Unexpected route');
    }
    json_decode($payload, true, flags: JSON_THROW_ON_ERROR);
    return '{"ok":true,"value":null}';
}

MediaPlayer::play('https://example.org/live.m3u8', video: true);
MediaPlayer::status();
try {
    MediaPlayer::play('file:///etc/passwd');
    throw new LogicException('Invalid input accepted');
} catch (InvalidArgumentException) {
}

echo "MediaPlayer contract passed\n";

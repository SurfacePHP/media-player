<?php

declare(strict_types=1);

namespace Surface\MediaPlayer;

use InvalidArgumentException;
use Surface\Native;
use Surface\NativeRequest;

final class MediaPlayer
{
    public static function play(string $url, bool $video = false): NativeRequest
    {
        if (!filter_var($url, FILTER_VALIDATE_URL) || !str_starts_with($url, 'https://')
            || parse_url($url, PHP_URL_USER) !== null || strlen($url) > 4096) {
            throw new InvalidArgumentException('Expected an HTTPS media URL.');
        }
        return Native::request('media_player', 'play', compact('url', 'video'));
    }

    public static function seek(int $milliseconds): NativeRequest
    {
        if ($milliseconds < 0) {
            throw new InvalidArgumentException('Invalid position.');
        }
        return Native::request('media_player', 'seek', compact('milliseconds'));
    }

    public static function pause(): NativeRequest
    {
        return Native::request('media_player', 'pause');
    }

    public static function resume(): NativeRequest
    {
        return Native::request('media_player', 'resume');
    }

    public static function stop(): NativeRequest
    {
        return Native::request('media_player', 'stop');
    }

    public static function status(): NativeRequest
    {
        return Native::request('media_player', 'status');
    }
}

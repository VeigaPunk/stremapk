// Copyright (C) 2026 Stremapk contributors
// SPDX-License-Identifier: GPL-2.0-only
//
// Installs the Torrentio addon once per account when it is missing. Runs after
// the core profile is ready, re-checks whenever profile.addons changes (login,
// API sync), and never blocks startup: failures are only logged.
//
// "Once" is remembered per account in localStorage after Torrentio has been
// seen installed, so an addon the user removes on purpose stays removed. A
// choice recorded by the 0.2.0 prompt (install or "Not now") counts as well.

const React = require('react');
const { useCore } = require('stremio/core');
const { useProfile } = require('stremio/common');

const TORRENTIO_HOST = 'torrentio.strem.fun';
const TORRENTIO_ID = 'com.stremio.torrentio.addon';
const TORRENTIO_MANIFEST_URL = 'https://torrentio.strem.fun/manifest.json';
const SEEN_KEY_PREFIX = 'stremapk.torrentio.seen.';
const LEGACY_CHOICE_KEY_PREFIX = 'stremapk.torrentio.choice.';
const MAX_ATTEMPTS_PER_ACCOUNT = 2;

const hasTorrentio = (addons) => {
    return Array.isArray(addons) && addons.some((addon) => {
        return (typeof addon?.transportUrl === 'string' && addon.transportUrl.includes(TORRENTIO_HOST)) ||
            addon?.manifest?.id === TORRENTIO_ID;
    });
};

const readSeen = (account) => {
    try {
        return localStorage.getItem(SEEN_KEY_PREFIX + account) !== null ||
            localStorage.getItem(LEGACY_CHOICE_KEY_PREFIX + account) !== null;
    } catch {
        return false;
    }
};

const writeSeen = (account) => {
    try {
        localStorage.setItem(SEEN_KEY_PREFIX + account, '1');
    } catch {
        // Storage unavailable: fall back to the per-session attempt limit.
    }
};

let manifestRequest = null;
const fetchManifest = () => {
    if (manifestRequest === null) {
        manifestRequest = fetch(TORRENTIO_MANIFEST_URL)
            .then((response) => {
                if (!response.ok) {
                    throw new Error(`HTTP ${response.status}`);
                }
                return response.json();
            })
            .catch((error) => {
                manifestRequest = null;
                throw error;
            });
    }
    return manifestRequest;
};

const AutoInstallTorrentio = () => {
    const core = useCore();
    const profile = useProfile();
    const attemptsRef = React.useRef({});
    const inFlightRef = React.useRef(false);
    const account = profile.auth?.user?._id ?? 'local';
    const addons = profile.addons;
    const latestRef = React.useRef({ account, addons });
    latestRef.current = { account, addons };

    React.useEffect(() => {
        if (hasTorrentio(addons)) {
            writeSeen(account);
            return;
        }

        const attempts = attemptsRef.current[account] ?? 0;
        if (inFlightRef.current || readSeen(account) || attempts >= MAX_ATTEMPTS_PER_ACCOUNT) {
            return;
        }

        attemptsRef.current[account] = attempts + 1;
        inFlightRef.current = true;
        fetchManifest()
            .then((manifest) => {
                const latest = latestRef.current;
                if (latest.account !== account || hasTorrentio(latest.addons)) {
                    return;
                }
                core.transport.dispatch({
                    action: 'Ctx',
                    args: {
                        action: 'InstallAddon',
                        args: {
                            manifest,
                            transportUrl: TORRENTIO_MANIFEST_URL,
                        }
                    }
                });
            })
            .catch((error) => {
                console.error('Torrentio auto-install failed: ', error);
            })
            .finally(() => {
                inFlightRef.current = false;
            });
    }, [core.transport, account, addons]);

    return null;
};

module.exports = AutoInstallTorrentio;

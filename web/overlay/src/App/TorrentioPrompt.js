// Copyright (C) 2026 Stremapk contributors
// SPDX-License-Identifier: GPL-2.0-only
//
// Offers the Torrentio community addon once per account. Nothing is installed
// without the user tapping Install: Stremio's terms say community addons are
// installed manually by the user, and Torrentio is a third-party service that
// neither Stremio nor Stremapk provides. Declining is remembered; the addon
// stays installable from the Addons screen at any time.

const React = require('react');
const { useLocation } = require('react-router');
const { useCore } = require('stremio/core');
const { useProfile } = require('stremio/common');
const { Button } = require('stremio/components');
const styles = require('./TorrentioPrompt.less');

const TORRENTIO_HOST = 'torrentio.strem.fun';
const TORRENTIO_ID = 'com.stremio.torrentio.addon';
const TORRENTIO_MANIFEST_URL = 'https://torrentio.strem.fun/manifest.json';
const CHOICE_KEY_PREFIX = 'stremapk.torrentio.choice.';
// Written by 0.1.0 and 0.3.0 to 0.5.0, which installed the addon without asking.
const LEGACY_SEEN_KEY_PREFIX = 'stremapk.torrentio.seen.';
// Only the Board shows the offer, so it never covers a dialog, a form or a details page.
const PROMPT_ROUTE = '/';

const hasTorrentio = (addons) => {
    return Array.isArray(addons) && addons.some((addon) => {
        return (typeof addon?.transportUrl === 'string' && addon.transportUrl.includes(TORRENTIO_HOST)) ||
            addon?.manifest?.id === TORRENTIO_ID;
    });
};

const readChoice = (account) => {
    try {
        return localStorage.getItem(CHOICE_KEY_PREFIX + account) !== null ||
            localStorage.getItem(LEGACY_SEEN_KEY_PREFIX + account) !== null;
    } catch {
        return false;
    }
};

const writeChoice = (account, choice) => {
    try {
        localStorage.setItem(CHOICE_KEY_PREFIX + account, choice);
    } catch {
        // Storage unavailable: the prompt simply returns next launch.
    }
};

const TorrentioPrompt = () => {
    const core = useCore();
    const profile = useProfile();
    const location = useLocation();
    const account = profile.auth?.user?._id ?? 'local';
    const installed = hasTorrentio(profile.addons);
    const [decided, setDecided] = React.useState(() => readChoice(account));
    const [busy, setBusy] = React.useState(false);
    const [error, setError] = React.useState(null);

    // The profile can change (sign-in, sign-out) while a manifest request is in
    // flight. An answer that arrives for another account must not install into
    // the profile now loaded, nor record a choice it did not make.
    const accountRef = React.useRef(account);
    accountRef.current = account;

    React.useEffect(() => {
        setDecided(readChoice(account));
        setError(null);
        setBusy(false);
    }, [account]);

    const dismiss = React.useCallback(() => {
        writeChoice(account, 'dismissed');
        setDecided(true);
    }, [account]);

    const install = React.useCallback(() => {
        const stillCurrent = () => accountRef.current === account;
        setBusy(true);
        setError(null);
        fetch(TORRENTIO_MANIFEST_URL)
            .then((response) => {
                if (!response.ok) {
                    throw new Error(`HTTP ${response.status}`);
                }
                return response.json();
            })
            .then((manifest) => {
                if (!stillCurrent()) {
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
                writeChoice(account, 'installed');
                setDecided(true);
            })
            .catch((installError) => {
                if (!stillCurrent()) {
                    return;
                }
                console.error('Torrentio install failed: ', installError);
                setError('Could not reach Torrentio. Check your connection and try again.');
            })
            .finally(() => {
                if (stillCurrent()) {
                    setBusy(false);
                }
            });
    }, [core.transport, account]);

    if (installed || decided || location.pathname !== PROMPT_ROUTE) {
        return null;
    }

    return (
        <div className={styles['torrentio-prompt']} role={'dialog'} aria-label={'Install Torrentio'}>
            <div className={styles['title']}>Add Torrentio?</div>
            <div className={styles['text']}>
                Torrentio is a third-party community addon, served from {TORRENTIO_HOST},
                that lists torrent streams. It is not made or endorsed by Stremio or Stremapk.
                Installing contacts that host and adds it to your addons, which sync to your
                Stremio account when you are signed in.
            </div>
            {error !== null ? <div className={styles['error']}>{error}</div> : null}
            <div className={styles['actions']}>
                <Button className={styles['secondary']} disabled={busy} onClick={dismiss}>
                    <div className={styles['label']}>Not now</div>
                </Button>
                <Button className={styles['primary']} disabled={busy} onClick={install}>
                    <div className={styles['label']}>{busy ? 'Installing...' : 'Install'}</div>
                </Button>
            </div>
        </div>
    );
};

module.exports = TorrentioPrompt;

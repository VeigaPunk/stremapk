// Copyright (C) 2017-2026 Smart code 203358507
// Modified for Stremapk on 2026-11-29: the bundle ships inside the APK, so the Workbox
// service worker is never registered. A controlling worker would serve stale
// precached assets after an APK update and turns the core worker script into a
// blob: URL, which breaks stremio-core-web's wasm loader. GPL-2.0.

import { useEffect } from 'react';

const RELOADED_KEY = 'stremapk-sw-removed';

const removeServiceWorkers = async () => {
    if (!('serviceWorker' in navigator)) {
        return;
    }

    const registrations = await navigator.serviceWorker.getRegistrations();
    await Promise.all(registrations.map((registration) => registration.unregister()));

    if ('caches' in window) {
        const keys = await caches.keys();
        await Promise.all(keys.filter((key) => key.startsWith('workbox-')).map((key) => caches.delete(key)));
    }

    // A page still controlled by an old worker keeps its broken core worker until reload.
    if (navigator.serviceWorker.controller !== null && sessionStorage.getItem(RELOADED_KEY) === null) {
        sessionStorage.setItem(RELOADED_KEY, '1');
        window.location.reload();
    }
};

const WebUpdateScreen = () => {
    useEffect(() => {
        removeServiceWorkers().catch((error) => {
            console.error('Service worker cleanup failed: ', error);
        });
    }, []);

    return null;
};

export default WebUpdateScreen;

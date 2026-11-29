// Copyright (C) 2017-2023 Smart code 203358507
// Modified for Stremapk on 2026-11-29: mobile-only bundle; the desktop viewport reset
// is removed so the WebView keeps width=device-width; the interface ships in English
// only, and strings in which the app names itself are overridden (GPL-2.0).

if (typeof process.env.SENTRY_DSN === 'string') {
    const Sentry = require('@sentry/browser');
    Sentry.init({ dsn: process.env.SENTRY_DSN });
}

const React = require('react');
const ReactDOM = require('react-dom/client');
const { HashRouter } = require('react-router-dom');
const i18n = require('i18next');
const { initReactI18next } = require('react-i18next');
// English only: other locales are left to forks. Requiring the one dictionary
// keeps the other fifty out of the bundle. Subtitle and audio language
// preferences are separate settings and are not affected.
const english = require('stremio-translations/en-US.json');
const App = require('./App');
const { default: WebUpdateScreen } = require('./App/WebUpdateScreen');
const { CoreProvider } = require('./core');
const { FileDropProvider, PlatformProvider } = require('./common');
const { WindowFocusedProvider } = require('./common/useRouteFocused');
const { name: os } = require('./common/Platform/device');

const translation = { ...english };

// Stremapk is an unofficial client installed on a device. Stremio's slogan and
// first-person product strings are not ours to present, and "this browser"
// wording is wrong inside an app. References to the Stremio account service
// (terms, privacy, marketing consent) are left untouched.
const APP_NAME = 'Stremapk';
const SELF_IDENTITY_KEYS = [
    'ABOUT_STREMIO',
    'RESTART_REQUIRED_MESSAGE',
    'UPDATER_TITLE',
    'UPGRADE',
    'MANUAL_UPDATE_TITLE',
    'MANUAL_UPDATE_LINE1',
    'STORAGE_FULL_TEXT',
    'EXTERNAL_OPENING_YOUTUBE',
    'EXTERNAL_OPENING_APP',
    'EXTERNAL_PLAYER_HINT',
];
SELF_IDENTITY_KEYS.forEach((key) => {
    if (typeof translation[key] === 'string') {
        translation[key] = translation[key].replace(/Stremio/g, APP_NAME);
    }
});
// The sign-in screen shows these two lines above the first credential field.
translation.WEBSITE_SLOGAN_NEW_NEW = 'Unofficial Android port of Stremio Web';
translation.WEBSITE_SLOGAN_ALL = 'Not affiliated with, sponsored by or endorsed by Stremio. Sign in to your Stremio account, or continue as a guest.';
Object.keys(translation).forEach((key) => {
    const deviceKey = key.endsWith('_THIS_BROWSER') ?
        key.replace(/_THIS_BROWSER$/, '_THIS_DEVICE')
        :
        key.endsWith('_IN_BROWSER') ? key.replace(/_IN_BROWSER$/, '_ON_DEVICE') : null;
    if (deviceKey !== null && typeof translation[deviceKey] === 'string') {
        translation[key] = translation[deviceKey];
    }
});

i18n
    .use(initReactI18next)
    .init({
        resources: { 'en-US': { translation } },
        lng: 'en-US',
        fallbackLng: 'en-US',
        interpolation: {
            escapeValue: false
        }
    });

const appInfo = {
    appVersion: process.env.VERSION,
    shellVersion: null,
    platform: globalThis.chrome?.webview ? 'desktop' : 'web',
    os,
    notificationTemplates: ['prompt', 'spotlight-intro']
};

const root = ReactDOM.createRoot(document.getElementById('app'));
root.render(
    <React.StrictMode>
        <PlatformProvider>
            <CoreProvider appInfo={appInfo}>
                <FileDropProvider>
                    <HashRouter>
                        <WindowFocusedProvider>
                            <WebUpdateScreen />
                            <App />
                        </WindowFocusedProvider>
                    </HashRouter>
                </FileDropProvider>
            </CoreProvider>
        </PlatformProvider>
    </React.StrictMode>
);

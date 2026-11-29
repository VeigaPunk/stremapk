// Copyright (C) 2017-2026 Smart code 203358507
// Modified for Stremapk on 2026-11-29: identifies this unofficial client, points
// support and source links at this project instead of Stremio's help desk,
// discloses network behaviour, and lists the license texts shipped inside the
// APK. GPL-2.0.

import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useToast } from 'stremio/common';
import { ModalDialog } from 'stremio/components';
import { Group, LinkRow, Row, RowButton } from '../components';
import styles from './Help.less';
import licenseStyles from './Licenses.less';

const PROJECT_URL = 'https://github.com/VeigaPunk/stremapk-android';
const LICENSES_PATH = '/licenses/';

type Props = {
    streamingServer: StreamingServer,
};

type LicenseEntry = {
    file: string,
    title: string,
    component?: string,
};

type OpenLicense = {
    title: string,
    text: string | null,
};

// The Android shell injects `window.StremioNative`; it is absent in a plain browser.
const nativeVersion = (): string | null => {
    const bridge: unknown = Reflect.get(window, 'StremioNative');
    if (typeof bridge !== 'object' || bridge === null || !('version' in bridge) || typeof bridge.version !== 'function') {
        return null;
    }

    try {
        const version: unknown = bridge.version();
        return typeof version === 'string' && version.length > 0 ? version : null;
    } catch {
        return null;
    }
};

const Help = ({ streamingServer }: Props) => {
    const { t } = useTranslation();
    const toast = useToast();
    const [licenses, setLicenses] = useState<LicenseEntry[]>([]);
    const [openLicense, setOpenLicense] = useState<OpenLicense | null>(null);

    useEffect(() => {
        let cancelled = false;
        fetch(`${LICENSES_PATH}index.json`)
            .then((response) => response.ok ? response.json() : [])
            .then((entries) => {
                if (!cancelled && Array.isArray(entries)) {
                    setLicenses(entries.filter((entry) => typeof entry?.file === 'string' && typeof entry?.title === 'string'));
                }
            })
            .catch(() => null);
        return () => {
            cancelled = true;
        };
    }, []);

    const versions = useMemo(() => {
        const settings = streamingServer?.settings?.type === 'Ready' ?
            streamingServer.settings.content as StreamingServerSettings : null;
        const appVersion = nativeVersion();

        return [
            ...(appVersion !== null ? [{ id: 'vApp', label: t('SETTINGS_APP_VERSION'), value: appVersion, display: appVersion }] : []),
            { id: 'vWeb', label: 'Stremio Web', value: `${process.env.VERSION} (${process.env.COMMIT_HASH})`, display: `${process.env.VERSION} · ${process.env.COMMIT_HASH?.slice(0, 7)}` },
            ...(settings?.serverVersion ? [{ id: 'vServer', label: t('SETTINGS_SERVER_VERSION'), value: settings.serverVersion, display: settings.serverVersion }] : []),
        ];
    }, [t, streamingServer?.settings]);

    const onCopyDetails = useCallback(() => {
        navigator.clipboard.writeText(versions.map(({ label, value }) => `${label}: ${value}`).join('\n'));

        toast.show({
            type: 'success',
            title: t('SETTINGS_VERSIONS_COPIED'),
            timeout: 2500,
        });
    }, [versions, t, toast]);

    const showLicense = useCallback(({ file, title }: LicenseEntry) => {
        setOpenLicense({ title, text: null });
        fetch(`${LICENSES_PATH}${encodeURIComponent(file)}`)
            .then((response) => {
                if (!response.ok) {
                    throw new Error(`HTTP ${response.status}`);
                }
                return response.text();
            })
            .then((text) => setOpenLicense({ title, text }))
            .catch(() => setOpenLicense({ title, text: 'This license text could not be loaded.' }));
    }, []);

    const closeLicense = useCallback(() => setOpenLicense(null), []);

    return (
        <React.Fragment>
            <Group title={t('SETTINGS_GROUP_HELP')}>
                <LinkRow label={'Report a problem with Stremapk'} href={`${PROJECT_URL}/issues`} />
            </Group>
            <Group title={t('ABOUT_STREMIO')}>
                <Row rowId={'unofficial'} variant={'thin'} label={'An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio.'} />
                {
                    versions.map(({ id, label, value, display }) => (
                        <Row key={id} rowId={id} label={label} variant={'thin'}>
                            <div className={styles['value']} title={value}>{display}</div>
                        </Row>
                    ))
                }
                <Row rowId={'copyDetails'} variant={'end'}>
                    <RowButton label={t('SETTINGS_COPY_DETAILS')} onClick={onCopyDetails} />
                </Row>
            </Group>
            <Group title={'Privacy and network'}>
                <Row
                    rowId={'privacyService'}
                    variant={'thin'}
                    label={'Stremio service'}
                    description={'Sign-in, library sync and the default catalogs are provided by Stremio under its own terms and privacy policy. Stremapk has no servers of its own.'}
                />
                <Row
                    rowId={'privacyEvents'}
                    variant={'thin'}
                    label={'Usage events'}
                    description={'When you are signed in, the bundled Stremio core can send usage events, including navigation, addon changes and playback information, linked to your account and this installation. In guest mode that event stream is off, but notification and experiment events can still be sent. Signed in or not, seek positions for some videos may be reported to Stremio. Stremapk cannot switch these off yet.'}
                />
                <Row
                    rowId={'privacyAddons'}
                    variant={'thin'}
                    label={'Addons'}
                    description={'An addon receives the catalog, search and stream requests you make through it. Stremio supplies the default addon list; some of those requests go to its services, and Local Files points to this device. Community addons such as Torrentio contact independent providers.'}
                />
                <Row
                    rowId={'privacyTorrents'}
                    variant={'thin'}
                    label={'Torrents'}
                    description={'Torrent playback contacts trackers, the DHT and peers. They see your IP address and which torrent you request, and parts of it may be uploaded to other peers while you watch.'}
                />
            </Group>
            <Group title={t('SETTINGS_GROUP_LEGAL')}>
                <LinkRow label={`Stremio · ${t('TERMS_OF_SERVICE')}`} href={'https://www.stremio.com/tos'} />
                <LinkRow label={`Stremio · ${t('PRIVACY_POLICY')}`} href={'https://www.stremio.com/privacy'} />
                <LinkRow label={`Stremapk · ${t('SETTINGS_SOURCE_CODE')}`} href={PROJECT_URL} />
                <LinkRow label={`Stremio Web · ${t('SETTINGS_SOURCE_CODE')}`} href={`https://github.com/stremio/stremio-web/tree/${process.env.COMMIT_HASH}`} />
            </Group>
            {
                licenses.length > 0 ?
                    <Group title={'Open-source licenses'}>
                        {
                            licenses.map((entry) => (
                                <Row key={entry.file} rowId={`license-${entry.file}`} label={entry.title} description={entry.component} variant={'thin'}>
                                    <RowButton label={'View'} onClick={() => showLicense(entry)} />
                                </Row>
                            ))
                        }
                    </Group>
                    :
                    null
            }
            {
                openLicense !== null ?
                    <ModalDialog className={licenseStyles['license-modal']} title={openLicense.title} onCloseRequest={closeLicense}>
                        <pre className={licenseStyles['license-text']}>{openLicense.text ?? 'Loading...'}</pre>
                    </ModalDialog>
                    :
                    null
            }
        </React.Fragment>
    );
};

export default Help;

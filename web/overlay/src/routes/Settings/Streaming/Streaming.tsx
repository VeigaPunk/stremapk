// Modified for Stremapk on 2026-11-29: rows this client cannot act on are not shown:
// the remote HTTPS endpoint and remote URL (the server is loopback-only), the caching
// drive picker (desktop shells only) and the transcoding profile (no transcoder).
// Cache size and torrent profile still update the in-app server. GPL-2.0.

import React from 'react';
import { useTranslation } from 'react-i18next';
import Icon from '@stremio/stremio-icons/react';
import { MultiselectMenu } from 'stremio/components';
import { Group, Row } from '../components';
import URLsManager from './URLsManager';
import useStreamingOptions from './useStreamingOptions';
import styles from './Streaming.less';

type Props = {
    profile: Profile,
    streamingServer: StreamingServer,
};

const Streaming = ({ profile, streamingServer }: Props) => {
    const { t } = useTranslation();

    const {
        cacheSizeSelect,
        settingsDisabled,
        torrentProfileSelect,
    } = useStreamingOptions(streamingServer);

    return (
        <React.Fragment>
            <Group rowId={'urls'} title={t('SETTINGS_GROUP_STREAMING_SERVER')} padded={true}>
                <URLsManager selectedUrl={profile.settings.streamingServerUrl} settings={streamingServer.settings} />
            </Group>
            {
                streamingServer.settings?.type === 'Ready' &&
                    <Group title={t('SETTINGS_GROUP_SERVER_OPTIONS')}>
                        {
                            cacheSizeSelect !== null &&
                                <Row rowId={'cache'} label={t('SETTINGS_SERVER_CACHE_SIZE')} control={'wide'}>
                                    <MultiselectMenu className={'multiselect'} portal={true} {...cacheSizeSelect} disabled={settingsDisabled} />
                                </Row>
                        }
                        {
                            torrentProfileSelect !== null &&
                                <Row rowId={'torrent'} label={t('SETTINGS_SERVER_TORRENT_PROFILE')} control={'wide'}>
                                    <MultiselectMenu className={'multiselect'} portal={true} {...torrentProfileSelect} disabled={settingsDisabled} />
                                </Row>
                        }
                    </Group>
            }
            {
                streamingServer.settings?.type === 'Err' &&
                    <Group>
                        <div className={styles['notice']} role={'status'}>
                            <Icon className={styles['icon']} name={'warning'} />
                            <div className={styles['text']}>
                                <div className={styles['title']}>{t('SETTINGS_SERVER_OFFLINE_TITLE')}</div>
                                <p className={styles['description']}>{t('SETTINGS_SERVER_OFFLINE_DESC')}</p>
                            </div>
                        </div>
                    </Group>
            }
        </React.Fragment>
    );
};

export default Streaming;

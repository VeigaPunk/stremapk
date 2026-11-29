// Copyright (C) 2017-2026 Smart code 203358507
// Modified for Stremapk on 2026-11-29: playback runs in the native Media3 player, so
// only the options it honours are shown. The web player's subtitle styling,
// keyboard seek steps, next-video popup and external-player options are
// removed from this page. GPL-2.0.

import React from 'react';
import { useTranslation } from 'react-i18next';
import { MultiselectMenu, Toggle } from 'stremio/components';
import { Group, Row } from '../components';
import usePlayerOptions from './usePlayerOptions';

type Props = {
    profile: Profile,
};

const Player = ({ profile }: Props) => {
    const { t } = useTranslation();

    const {
        subtitlesLanguageSelect,
        audioLanguageSelect,
        bingeWatchingToggle,
    } = usePlayerOptions(profile);

    return (
        <React.Fragment>
            <Group title={t('SETTINGS_SECTION_SUBTITLES')}>
                <Row rowId={'subLang'} label={t('SETTINGS_SUBTITLES_LANGUAGE')} control={'wide'}>
                    <MultiselectMenu className={'multiselect'} portal={true} {...subtitlesLanguageSelect} />
                </Row>
            </Group>
            <Group title={t('SETTINGS_SECTION_AUDIO')}>
                <Row rowId={'audio'} label={t('SETTINGS_DEFAULT_AUDIO_TRACK')} control={'wide'}>
                    <MultiselectMenu className={'multiselect'} portal={true} {...audioLanguageSelect} />
                </Row>
            </Group>
            <Group title={t('SETTINGS_SECTION_AUTO_PLAY')}>
                <Row rowId={'auto'} label={t('AUTO_PLAY')}>
                    <Toggle aria-label={t('AUTO_PLAY')} {...bingeWatchingToggle} />
                </Row>
            </Group>
        </React.Fragment>
    );
};

export default Player;

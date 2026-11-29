// Part of Stremio/stremio-web, Copyright (C) Smart code 203358507. GPL-2.0.
// Modified for Stremapk on 2026-11-29: the interface ships in English only, so
// the UI language selector is removed.

import React from 'react';
import { useTranslation } from 'react-i18next';
import { Scale, Toggle } from 'stremio/components';
import { Group, Row } from '../components';
import useInterfaceOptions from './useInterfaceOptions';
import SpotlightSettings, { type SpotlightState } from './SpotlightSettings';

type Props = {
    profile: Profile,
    spotlight: SpotlightState,
};

const Interface = ({ profile, spotlight }: Props) => {
    const { t } = useTranslation();

    const {
        interfaceSize,
        hideSpoilersToggle,
        gamepadSupportToggle,
    } = useInterfaceOptions(profile);

    return (
        <React.Fragment>
            <Group title={'Display'}>
                <Row rowId={'zoom'} label={t('SETTINGS_UI_ZOOM')} control={'scale'} stackOnPhone={true}>
                    <Scale {...interfaceSize} />
                </Row>
            </Group>
            <Group title={t('SETTINGS_SECTION_BOARD')}>
                <SpotlightSettings profile={profile} spotlight={spotlight} />
            </Group>
            <Group title={t('SETTINGS_GROUP_BEHAVIOR')}>
                <Row rowId={'blur'} label={t('SETTINGS_BLUR_UNWATCHED_IMAGE')}>
                    <Toggle aria-label={t('SETTINGS_BLUR_UNWATCHED_IMAGE')} {...hideSpoilersToggle} />
                </Row>
                <Row rowId={'gamepad'} label={t('SETTINGS_GAMEPAD')}>
                    <Toggle aria-label={t('SETTINGS_GAMEPAD')} {...gamepadSupportToggle} />
                </Row>
            </Group>
        </React.Fragment>
    );
};

export default Interface;

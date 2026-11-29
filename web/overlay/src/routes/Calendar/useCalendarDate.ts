// Part of Stremio/stremio-web, Copyright (C) Smart code 203358507. GPL-2.0.
// Modified for Stremapk on 2026-11-29: dates are formatted in English, like the
// rest of the interface, instead of in the profile's interface language.

import { useCallback } from 'react';

const LOCALE = 'en-US';

const useCalendarDate = (_profile: Profile) => {
    const toMonth = useCallback((calendarDate: CalendarDate | CalendarSelectableDate | null, format: 'short' | 'long'): string => {
        if (!calendarDate) return '';

        const date = new Date();
        date.setDate(1);
        date.setMonth(calendarDate.month - 1);

        return date.toLocaleString(LOCALE, {
            month: format,
        });
    }, []);

    const toMonthYear = useCallback((calendarDate: CalendarDate | null): string => {
        if (!calendarDate) return '';

        const date = new Date();
        date.setDate(1);
        date.setMonth(calendarDate.month - 1);
        date.setFullYear(calendarDate.year);

        return date.toLocaleString(LOCALE, {
            month: 'long',
            year: 'numeric',
        });
    }, []);

    const toDayMonth = useCallback((calendarDate: CalendarDate | null): string => {
        if (!calendarDate) return '';

        const date = new Date(calendarDate.year, calendarDate.month - 1, calendarDate.day);

        return date.toLocaleString(LOCALE, {
            weekday: 'long',
            day: 'numeric',
            month: 'long',
        });
    }, []);

    return {
        toMonth,
        toMonthYear,
        toDayMonth,
    };
};

export default useCalendarDate;

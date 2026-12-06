import type { Game } from '../api/queries'
import i18n, { currentLanguage } from '../i18n'

// Formatters follow the interface language.
function formatters() {
  const locale = currentLanguage()
  return {
    money: new Map<string, Intl.NumberFormat>(),
    share: new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 0, roundingMode: 'floor' }),
    change: new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 1, signDisplay: 'exceptZero' }),
    number: new Intl.NumberFormat(locale),
    day: new Intl.DateTimeFormat(locale, { dateStyle: 'medium' }),
    moment: new Intl.DateTimeFormat(locale, { dateStyle: 'short', timeStyle: 'short' }),
    languages: new Intl.DisplayNames([locale], { type: 'language' }),
  }
}
let cache: { lang: string; value: ReturnType<typeof formatters> } | null = null
function format() {
  if (cache?.lang !== currentLanguage()) cache = { lang: currentLanguage(), value: formatters() }
  return cache.value
}

/** Share from 0 to 1 as a whole percentage ("96 %" in French). Rounded down: 99.6 % is not
 * every card. */
export function formatShare(share: number): string {
  return format().share.format(share)
}

/** Relative change (0.015 = "+1.5 %"), signed. */
export function formatChange(change: number): string {
  return format().change.format(change)
}

export function formatNumber(value: number): string {
  return format().number.format(value)
}

/** API decimals arrive as strings ("12.50"). Currency: ISO code of the price source. */
export function formatMoney(value: string | number | null | undefined, currency = 'EUR'): string {
  if (value === null || value === undefined || value === '') return '—'
  const { money } = format()
  let formatter = money.get(currency)
  if (!formatter) {
    formatter = new Intl.NumberFormat(currentLanguage(), { style: 'currency', currency })
    money.set(currency, formatter)
  }
  return formatter.format(Number(value))
}

export function formatDate(value: string | null | undefined): string {
  return value ? format().day.format(new Date(value)) : '—'
}

export function formatDateTime(value: string | null | undefined): string {
  return value ? format().moment.format(new Date(value)) : '—'
}

export function languageName(code: string): string {
  try {
    const name = format().languages.of(code) ?? code
    return name.charAt(0).toLocaleUpperCase(currentLanguage()) + name.slice(1)
  } catch {
    return code
  }
}

/** Cardmarket grading scale, with Cardmarket's badge colors and the text readable on them. */
export const CONDITIONS = [
  { code: 'MT', name: 'Mint', color: '#17a2b8', text: 'text-white' },
  { code: 'NM', name: 'Near Mint', color: '#3caf56', text: 'text-white' },
  { code: 'EX', name: 'Excellent', color: '#82891e', text: 'text-white' },
  { code: 'GD', name: 'Good', color: '#ffc107', text: 'text-neutral-900' },
  { code: 'LP', name: 'Light Played', color: '#fd8b2b', text: 'text-white' },
  { code: 'PL', name: 'Played', color: '#e56874', text: 'text-white' },
  { code: 'PO', name: 'Poor', color: '#dc3545', text: 'text-white' },
] as const

/** Cardmarket page of a product, in the interface language (Cardmarket redirects the
 * product id to the product page). */
/** Finish name from the game plugin, translated when the dictionary knows it. */
export function finishName(game: Game | undefined, code: string): string {
  return i18n.t(game?.finishes.find((f) => f.code === code)?.name ?? code)
}

export function conditionName(code: string): string {
  const condition = CONDITIONS.find((c) => c.code === code)
  return condition ? i18n.t(condition.name) : code
}

/** Country whose flag stands for a card language. */
export const LANGUAGE_FLAGS: Record<string, string> = {
  en: 'gb',
  fr: 'fr',
  de: 'de',
  it: 'it',
  es: 'es',
  pt: 'pt',
  ja: 'jp',
  ko: 'kr',
  'zh-hans': 'cn',
  'zh-hant': 'tw',
  th: 'th',
  id: 'id',
  ru: 'ru',
}

/** Lower case without accents, to filter lists the way the catalog search works. */
export function normalize(text: string): string {
  return text.normalize('NFKD').replace(/\p{M}/gu, '').toLowerCase()
}

/** Dialogs of a deck line: its printing, and the copies allocated to the deck. */
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { api, call } from '../../api/client'
import { useDeck, useGame } from '../../api/queries'
import { ConditionBadge, FinishBadge, LangFlag } from '../../components/Badges'
import { CardImage } from '../../components/CardImage'
import { Modal } from '../../components/Modal'
import { useDeckMutation, type Entry, type Row } from './lines'

/** The card's printings, to ask for one in a deck line (all its copies, or one copy split
 * off into its own line), or any printing. */
export function PrintingDialog({ deckId, gameId, row, split, onClose }: { deckId: number; gameId: string; row: Row | null; split: boolean; onClose: () => void }) {
  const { t } = useTranslation()
  const printings = useQuery({
    queryKey: ['deck-printings', deckId, row?.entry.card_id],
    enabled: !!row,
    queryFn: () => call(api.GET('/api/decks/{deck_id}/cards/{card_id}/printings', { params: { path: { deck_id: deckId, card_id: row!.entry.card_id } } })),
  })
  const move = useDeckMutation(deckId, (to: number | null) =>
    call(
      api.POST('/api/decks/{deck_id}/cards/move', {
        params: { path: { deck_id: deckId } },
        body: { card_id: row!.entry.card_id, section: row!.line.section, printing_id: row!.line.printing_id, to_printing_id: to, quantity: split ? 1 : null },
      }),
    ),
  )
  const choose = (to: number | null) => move.mutate(to, { onSuccess: onClose })
  const current = row?.line.printing_id ?? null

  return (
    row && (
      <Modal open onClose={onClose} className="max-w-3xl">
        <h3 className="text-2xl">{split ? t('Split off one copy of {{name}}', { name: row.entry.name }) : t('Printing of {{name}}', { name: row.entry.name })}</h3>
        <p className="py-1 text-sm text-base-content/70">
          {split
            ? t('One copy gets its own line, asking for the printing chosen.')
            : t('The {{n}} copies of this line ask for the printing chosen; format rules count every printing of the card together.', { n: row.line.quantity })}
        </p>
        <button type="button" className={`btn btn-sm mt-2 ${current === null && !split ? 'btn-primary' : 'btn-ghost'}`} disabled={move.isPending || (current === null && !split)} onClick={() => choose(null)}>
          {t('Any printing')}
        </button>
        {printings.isPending ? (
          <span className="loading loading-spinner m-auto block" />
        ) : (
          <div className="mt-3 grid max-h-[60vh] grid-cols-3 gap-3 overflow-y-auto sm:grid-cols-4 md:grid-cols-5">
            {(printings.data ?? []).map((p) => (
              <button
                key={p.id}
                type="button"
                className={`flex flex-col gap-1 rounded-box p-1 text-left transition hover:bg-base-200 ${p.id === current ? 'ring-2 ring-primary' : ''}`}
                disabled={move.isPending || (p.id === current && !split)}
                onClick={() => choose(p.id)}
              >
                <CardImage thumb src={p.image} alt="" game={gameId} />
                <span className="font-mono text-xs">
                  {p.set_code} {p.collector_number}
                </span>
                <span className="truncate text-xs text-base-content/70" title={p.set_name}>
                  {p.set_name}
                </span>
                {p.owned > 0 && <span className="badge badge-xs badge-info badge-soft">{t('Owned {{n}} · free {{free}}', { n: p.owned, free: p.available })}</span>}
              </button>
            ))}
          </div>
        )}
        <div className="modal-action">
          <button className="btn" onClick={onClose}>
            {t('Close')}
          </button>
        </div>
      </Modal>
    )
  )
}

/** The user's copies of a card (every printing): allocate or release them one by one. */
export function CopiesDialog({ deckId, entry, onClose }: { deckId: number; entry: Entry | null; onClose: () => void }) {
  const { t } = useTranslation()
  const { data: detail } = useDeck(deckId)
  const game = useGame(detail?.deck.game_id)
  const client = useQueryClient()
  const items = useQuery({
    queryKey: ['deck-items', deckId, entry?.card_id],
    enabled: !!entry,
    queryFn: () => call(api.GET('/api/decks/{deck_id}/cards/{card_id}/items', { params: { path: { deck_id: deckId, card_id: entry!.card_id } } })),
  })
  const change = useDeckMutation(deckId, ({ path, itemId }: { path: 'allocate' | 'release'; itemId: number }) =>
    call(
      api.POST(path === 'allocate' ? '/api/decks/{deck_id}/allocate' : '/api/decks/{deck_id}/release', {
        params: { path: { deck_id: deckId } },
        body: { card_id: entry!.card_id, quantity: 1, item_id: itemId },
      }),
    ),
  )
  const run = (path: 'allocate' | 'release', itemId: number) =>
    change.mutate({ path, itemId }, { onSettled: () => client.invalidateQueries({ queryKey: ['deck-items', deckId] }) })
  const current = detail?.entries.find((e) => e.card_id === entry?.card_id) ?? entry
  // Printings the deck's lines ask for.
  const asked = new Set((current?.lines ?? []).map((l) => l.printing_id).filter((p) => p !== null))

  return (
    entry &&
    current && (
      <Modal open onClose={onClose} className="max-w-2xl">
        <h3 className="text-2xl">{t('Copies of {{name}}', { name: current.name })}</h3>
        <p className="py-1 text-sm text-base-content/70">
          {t('This deck asks for {{requested}}, {{allocated}} allocated here.', { requested: current.requested, allocated: current.allocated })}{' '}
          {t('Allocating sets a copy aside for this deck: your collection keeps it, other decks no longer see it as available.')}
        </p>
        {items.isPending ? (
          <span className="loading loading-spinner m-auto block" />
        ) : (items.data ?? []).length === 0 ? (
          <p className="py-4 text-center text-sm text-base-content/70">{t('You own no copy of this card.')}</p>
        ) : (
          <ul className="mt-2 flex flex-col gap-2">
            {(items.data ?? []).map((item) => (
              <li key={item.id} className="flex flex-wrap items-center gap-2 rounded-box bg-base-200 px-3 py-2">
                <span className="block w-8 shrink-0">
                  <CardImage thumb="small" src={item.image} alt="" game={detail?.deck.game_id} />
                </span>
                <span className="font-mono text-xs">
                  {item.set_code} {item.collector_number}
                </span>
                {asked.has(item.printing_id) && <span className="badge badge-xs badge-primary badge-soft">{t('Asked for')}</span>}
                <FinishBadge game={game} finish={item.finish} />
                <ConditionBadge condition={item.condition} />
                <LangFlag lang={item.language} />
                <span className="text-xs text-base-content/70">
                  {t('{{owned}} owned · {{here}} here · {{elsewhere}} in other decks · {{free}} free', {
                    owned: item.quantity,
                    here: item.allocated,
                    elsewhere: item.allocated_elsewhere,
                    free: item.free,
                  })}
                </span>
                <span className="ml-auto flex gap-1">
                  <button className="btn btn-ghost btn-xs" disabled={item.allocated === 0 || change.isPending} onClick={() => run('release', item.id)}>
                    {t('Release')}
                  </button>
                  <button
                    className="btn btn-primary btn-xs"
                    disabled={item.free === 0 || current.allocated >= current.requested || change.isPending}
                    onClick={() => run('allocate', item.id)}
                  >
                    {t('Allocate')}
                  </button>
                </span>
              </li>
            ))}
          </ul>
        )}
        <div className="modal-action">
          <button className="btn" onClick={onClose}>
            {t('Close')}
          </button>
        </div>
      </Modal>
    )
  )
}

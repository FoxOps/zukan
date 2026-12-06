/** A deck's lines: types and the mutation that changes them. */
import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { Schemas } from '../../api/client'

export type Detail = Schemas['DeckDetailOut']
export type Entry = Schemas['DeckEntryOut']
export type Line = Schemas['DeckLineOut']
// One line of a card in a section: a printing asked for, or any.
export type Row = { entry: Entry; line: Line }

export function useDeckMutation<T>(deckId: number, fn: (body: T) => Promise<Detail>) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: fn,
    onSuccess: (detail) => {
      client.setQueryData(['decks', deckId], detail)
      void client.invalidateQueries({ queryKey: ['decks'], exact: true })
    },
  })
}

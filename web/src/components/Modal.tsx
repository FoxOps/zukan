import type { FormEvent, ReactNode } from 'react'
import { useTranslation } from 'react-i18next'

const BOX = 'modal-box rounded-[20px] animate-in fade-in zoom-in-95 duration-200'

/** daisyUI modal: its box (a form with `onSubmit`) is only rendered while open; the
 * backdrop and Escape close it. */
export function Modal({
  open,
  onClose,
  className = '',
  onSubmit,
  children,
}: {
  open: boolean
  onClose: () => void
  className?: string
  onSubmit?: () => void
  children: ReactNode
}) {
  const { t } = useTranslation()
  const box = `${BOX} ${className}`.trim()
  return (
    <dialog className={`modal ${open ? 'modal-open' : ''}`} onClose={onClose}>
      {open &&
        (onSubmit ? (
          <form
            className={box}
            onSubmit={(e: FormEvent) => {
              e.preventDefault()
              onSubmit()
            }}
          >
            {children}
          </form>
        ) : (
          <div className={box}>{children}</div>
        ))}
      <form method="dialog" className="modal-backdrop">
        <button onClick={onClose}>{t('Close')}</button>
      </form>
    </dialog>
  )
}

/** "Are you sure?" dialog: title, text, Cancel and the confirming button. */
export function ConfirmDialog({
  open,
  onClose,
  title,
  children,
  confirmLabel,
  onConfirm,
  pending = false,
  disabled = false,
  tone = 'error',
}: {
  open: boolean
  onClose: () => void
  title: ReactNode
  children?: ReactNode
  confirmLabel: ReactNode
  onConfirm: () => void
  pending?: boolean
  disabled?: boolean
  tone?: 'error' | 'warning'
}) {
  const { t } = useTranslation()
  return (
    <Modal open={open} onClose={onClose}>
      <h3 className="text-2xl">{title}</h3>
      {children}
      <div className="modal-action">
        <button className="btn btn-ghost" onClick={onClose}>
          {t('Cancel')}
        </button>
        <button
          className={`btn ${tone === 'warning' ? 'btn-warning' : 'btn-error'}`}
          disabled={disabled || pending}
          onClick={onConfirm}
        >
          {pending && <span className="loading loading-spinner loading-sm" />}
          {confirmLabel}
        </button>
      </div>
    </Modal>
  )
}

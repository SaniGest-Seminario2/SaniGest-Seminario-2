import { useId, useState } from 'react'
import { useGetMeQuery } from '@/features/session/sessionApi'
import { Alert, Button, Panel, SelectField } from '@/shared/ui'
import { useGetMembersQuery } from '../api/teamApi'
import { memberDisplayName } from '../model/memberDisplayName'
import { TransferOwnershipDialog } from './TransferOwnershipDialog'
import styles from '../team.module.css'

/** Máximo que admite el backend por página; una empresa pyme no debería tener más miembros activos que esto. */
const MAX_PAGE_SIZE = 100

export function TransferOwnershipSection({ companyId, companyName }: { companyId: number; companyName: string }) {
  const { data: me } = useGetMeQuery()
  const { data, isLoading } = useGetMembersQuery({ companyId, page: 0, size: MAX_PAGE_SIZE, status: 'ACTIVE' })
  const [selected, setSelected] = useState('')
  const [confirming, setConfirming] = useState(false)
  const [done, setDone] = useState(false)
  const headingId = useId()

  const candidates = (data?.items ?? []).filter((m) => m.userId !== me?.id && m.status === 'ACTIVE')
  const target = candidates.find((m) => m.userId === selected)
  const label = (userId: string) => {
    const member = candidates.find((m) => m.userId === userId)
    return member ? memberDisplayName(member, me?.id).name : ''
  }

  return (
    <Panel aria-labelledby={headingId} className={styles.panel}>
      <h3 id={headingId} className={styles.sectionTitleFirst}>Transferir propiedad</h3>
      <p className={styles.intro}>El nuevo propietario debe ser un miembro activo. Tú pasarás a ser Administrador.</p>
      {done && <Alert variant="success">Propiedad transferida</Alert>}
      {!done && (isLoading ? <p>Cargando miembros…</p> : candidates.length === 0 ? (
        <p>No hay otros miembros activos a quien transferir la empresa.</p>
      ) : (
        <form onSubmit={(event) => { event.preventDefault(); if (target) setConfirming(true) }} style={{ display: 'grid', gap: 16, maxWidth: 420 }}>
          <SelectField label="Nuevo propietario" required value={selected} onChange={(event) => setSelected(event.target.value)}
            options={[{ value: '', label: 'Elige un miembro' }, ...candidates.map((m) => ({ value: m.userId, label: memberDisplayName(m, me?.id).name }))]} />
          <div><Button type="submit" variant="danger" disabled={!target}>Transferir propiedad</Button></div>
        </form>
      ))}
      {target && (
        <TransferOwnershipDialog open={confirming} companyId={companyId} companyName={companyName}
          newOwnerUserId={target.userId} newOwnerLabel={label(target.userId)}
          onClose={() => setConfirming(false)}
          onTransferred={() => { setConfirming(false); setDone(true); setSelected('') }} />
      )}
    </Panel>
  )
}

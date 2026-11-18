import { useEffect, useState } from 'react';
import { initials } from './communicationApi';
import { cachedCommunicationPhoto, loadCommunicationPhoto } from './photoCache';

/**
 * Avatar de agente o supervisor: la foto de DHO cuando existe (hasPhoto) y, mientras carga o si no hay foto, las
 * iniciales del nombre completo.
 */
export default function PersonAvatar({ employeeId, name, photoUrl, hasPhoto, className = 'comm-avatar blue' }: {
  employeeId?: string; name?: string | null; photoUrl?: string; hasPhoto?: boolean; className?: string;
}) {
  const canLoad = !!employeeId && !!photoUrl && hasPhoto !== false;
  const [src, setSrc] = useState<string | null>(() => canLoad ? cachedCommunicationPhoto(employeeId!) : null);
  useEffect(() => {
    if (!canLoad) { setSrc(null); return; }
    let current = true;
    setSrc(cachedCommunicationPhoto(employeeId!));
    void loadCommunicationPhoto(employeeId!, photoUrl!).then(url => { if (current) setSrc(url); });
    return () => { current = false; };
  }, [employeeId, photoUrl, canLoad]);
  return <span className={`${className}${src ? ' has-photo' : ''}`} aria-hidden="true">
    {src ? <img src={src} alt="" /> : initials(name)}
  </span>;
}

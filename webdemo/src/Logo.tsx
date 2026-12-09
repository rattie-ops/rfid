// ASW-RFID neon logo (same drawing as the Android app icon).
export default function Logo({ size = 32 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 108 108" role="img" aria-label="ASW-RFID">
      <defs>
        <radialGradient id="aswbg" cx="0.5" cy="0.45" r="0.7">
          <stop offset="0" stopColor="#0D2E55" />
          <stop offset="1" stopColor="#030B1A" />
        </radialGradient>
      </defs>
      <rect width="108" height="108" rx="26" fill="url(#aswbg)" />
      <g fill="none" strokeLinecap="round" strokeLinejoin="round">
      <path d="M37,34 H71 A6,6 0 0,1 77,40 V74 A6,6 0 0,1 71,80 H37 A6,6 0 0,1 31,74 V40 A6,6 0 0,1 37,34 Z" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={6.1} />
      <path d="M50.72,29.71 A4,4 0 0,1 57.28,29.71" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={6.1} />
      <path d="M47.45,27.41 A8,8 0 0,1 60.55,27.41" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={6.1} />
      <path d="M44.17,25.12 A12,12 0 0,1 63.83,25.12" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={6.1} />
      <path d="M39.5,50 L43.0,40 L46.5,50 M40.8,46.4 H45.2" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={6.0} />
      <path d="M55.9,41.8 C55.0,40.5 54.0,40 53.0,40 C51.0,40 49.9,41.2 49.9,42.7 C49.9,46.6 56.2,43.6 56.2,47.3 C56.2,48.9 54.8,50 52.9,50 C51.5,50 50.4,49.4 49.7,48.2" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={6.0} />
      <path d="M59.5,40 L61.5,50 L64.0,43.5 L66.5,50 L68.5,40" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={6.0} />
      <path d="M37.5,64 V54 H42.0 A2.5,2.5 0 0,1 42.0,59 H37.5 M41.5,59 L44.5,64" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={6.0} />
      <path d="M53,54 H47 V64 M47,59 H51.8" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={6.0} />
      <path d="M58.0,54 V64 M55.5,54 H60.5 M55.5,64 H60.5" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={6.0} />
      <path d="M63,54 V64 H65.5 A5,5 0 0,0 65.5,54 Z" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={6.0} />
      <path d="M37,68 V77 H71 V68" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={5.6} />
      <path d="M40,68 V74 H68 V68" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={5.6} />
      <path d="M49,68.5 H59 V71.5 L57.5,73 H49 Z" stroke="#29B6F6" strokeOpacity={0.18} strokeWidth={5.6} />
      <path d="M37,34 H71 A6,6 0 0,1 77,40 V74 A6,6 0 0,1 71,80 H37 A6,6 0 0,1 31,74 V40 A6,6 0 0,1 37,34 Z" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.6} />
      <path d="M50.72,29.71 A4,4 0 0,1 57.28,29.71" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.6} />
      <path d="M47.45,27.41 A8,8 0 0,1 60.55,27.41" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.6} />
      <path d="M44.17,25.12 A12,12 0 0,1 63.83,25.12" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.6} />
      <path d="M39.5,50 L43.0,40 L46.5,50 M40.8,46.4 H45.2" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.5} />
      <path d="M55.9,41.8 C55.0,40.5 54.0,40 53.0,40 C51.0,40 49.9,41.2 49.9,42.7 C49.9,46.6 56.2,43.6 56.2,47.3 C56.2,48.9 54.8,50 52.9,50 C51.5,50 50.4,49.4 49.7,48.2" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.5} />
      <path d="M59.5,40 L61.5,50 L64.0,43.5 L66.5,50 L68.5,40" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.5} />
      <path d="M37.5,64 V54 H42.0 A2.5,2.5 0 0,1 42.0,59 H37.5 M41.5,59 L44.5,64" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.5} />
      <path d="M53,54 H47 V64 M47,59 H51.8" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.5} />
      <path d="M58.0,54 V64 M55.5,54 H60.5 M55.5,64 H60.5" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.5} />
      <path d="M63,54 V64 H65.5 A5,5 0 0,0 65.5,54 Z" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.5} />
      <path d="M37,68 V77 H71 V68" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.1} />
      <path d="M40,68 V74 H68 V68" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.1} />
      <path d="M49,68.5 H59 V71.5 L57.5,73 H49 Z" stroke="#29B6F6" strokeOpacity={0.45} strokeWidth={3.1} />
      <path d="M37,34 H71 A6,6 0 0,1 77,40 V74 A6,6 0 0,1 71,80 H37 A6,6 0 0,1 31,74 V40 A6,6 0 0,1 37,34 Z" stroke="#C9F4FF" strokeWidth={1.2} />
      <path d="M50.72,29.71 A4,4 0 0,1 57.28,29.71" stroke="#C9F4FF" strokeWidth={1.2} />
      <path d="M47.45,27.41 A8,8 0 0,1 60.55,27.41" stroke="#C9F4FF" strokeWidth={1.2} />
      <path d="M44.17,25.12 A12,12 0 0,1 63.83,25.12" stroke="#C9F4FF" strokeWidth={1.2} />
      <path d="M39.5,50 L43.0,40 L46.5,50 M40.8,46.4 H45.2" stroke="#C9F4FF" strokeWidth={1.12} />
      <path d="M55.9,41.8 C55.0,40.5 54.0,40 53.0,40 C51.0,40 49.9,41.2 49.9,42.7 C49.9,46.6 56.2,43.6 56.2,47.3 C56.2,48.9 54.8,50 52.9,50 C51.5,50 50.4,49.4 49.7,48.2" stroke="#C9F4FF" strokeWidth={1.12} />
      <path d="M59.5,40 L61.5,50 L64.0,43.5 L66.5,50 L68.5,40" stroke="#C9F4FF" strokeWidth={1.12} />
      <path d="M37.5,64 V54 H42.0 A2.5,2.5 0 0,1 42.0,59 H37.5 M41.5,59 L44.5,64" stroke="#C9F4FF" strokeWidth={1.12} />
      <path d="M53,54 H47 V64 M47,59 H51.8" stroke="#C9F4FF" strokeWidth={1.12} />
      <path d="M58.0,54 V64 M55.5,54 H60.5 M55.5,64 H60.5" stroke="#C9F4FF" strokeWidth={1.12} />
      <path d="M63,54 V64 H65.5 A5,5 0 0,0 65.5,54 Z" stroke="#C9F4FF" strokeWidth={1.12} />
      <path d="M37,68 V77 H71 V68" stroke="#C9F4FF" strokeWidth={0.83} />
      <path d="M40,68 V74 H68 V68" stroke="#C9F4FF" strokeWidth={0.83} />
      <path d="M49,68.5 H59 V71.5 L57.5,73 H49 Z" stroke="#C9F4FF" strokeWidth={0.83} />
      </g>
    </svg>
  );
}

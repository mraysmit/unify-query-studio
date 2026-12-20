export const esc = value => String(value ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
export const ico = name => `<svg class="icon" aria-hidden="true"><use href="#i-${name}"/></svg>`;

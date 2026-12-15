document.addEventListener('DOMContentLoaded', () => {
  const header = document.getElementById('kc-header');
  if (header) {
    const brand = document.getElementById('kc-header-wrapper');
    if (brand) {
      brand.replaceChildren();
      const logo = document.createElement('span');
      logo.className = 'sg-brand-icon';
      logo.setAttribute('aria-hidden', 'true');
      const letter = document.createElement('span');
      letter.textContent = 'S';
      logo.append(letter);
      const wordmark = document.createElement('span');
      wordmark.className = 'sg-brand-wordmark';
      const name = document.createElement('strong');
      name.textContent = 'SaniGest';
      const byline = document.createElement('small');
      byline.textContent = 'POR SANISA';
      wordmark.append(name, byline);
      brand.append(logo, wordmark);
    }
    const hero = document.createElement('div');
    hero.className = 'sg-hero-copy';
    const title = document.createElement('h2');
    title.textContent = 'Tu negocio, bajo control.';
    const description = document.createElement('p');
    description.textContent = 'Gestiona tus operaciones y toma mejores decisiones desde un solo lugar.';
    const benefits = document.createElement('ul');
    [['fa-chart-line', 'Control financiero'], ['fa-briefcase', 'Gestión administrativa'], ['fa-shield-alt', 'Gestión de accesos']].forEach(([icon, label]) => {
      const item = document.createElement('li');
      const symbol = document.createElement('i');
      symbol.className = `sg-benefit-icon fas ${icon}`;
      symbol.setAttribute('aria-hidden', 'true');
      item.append(symbol, document.createTextNode(label));
      benefits.append(item);
    });
    hero.append(title, description, benefits);
    const footer = document.createElement('small');
    footer.className = 'sg-hero-footer';
    footer.textContent = 'Una solución para empresas dominicanas.';
    header.append(hero, footer);
  }

  const pageTitle = document.getElementById('kc-page-title');
  const isLogin = document.getElementById('kc-form-login');
  const isRegistration = document.getElementById('kc-register-form');
  if (isLogin) {
    const username = document.getElementById('username');
    [['username', 'fa-envelope'], ['password', 'fa-lock']].forEach(([id, icon]) => {
      const input = document.getElementById(id);
      if (!input) return;
      const symbol = document.createElement('i');
      symbol.className = `sg-input-icon fas ${icon}`;
      symbol.setAttribute('aria-hidden', 'true');
      input.parentElement.classList.add('sg-icon-field');
      input.before(symbol);
    });
    const submit = isLogin.querySelector('[type="submit"]');
    if (username && submit) {
      const label = document.createElement('label');
      label.className = 'sg-remember-email';
      const checkbox = document.createElement('input');
      checkbox.type = 'checkbox';
      label.append(checkbox, document.createTextNode('Recordar mi correo'));
      const buttonGroup = submit.closest('.pf-v5-c-form__group') || submit.parentElement;
      buttonGroup.before(label);
      try {
        const savedEmail = localStorage.getItem('sanigest-remembered-email');
        if (savedEmail) {
          if (!username.value) username.value = savedEmail;
          checkbox.checked = true;
        }
      } catch (_) { /* Storage may be disabled by the browser. */ }
      isLogin.addEventListener('submit', () => {
        try {
          if (checkbox.checked && username.value) localStorage.setItem('sanigest-remembered-email', username.value);
          else localStorage.removeItem('sanigest-remembered-email');
        } catch (_) { /* Login still works without browser storage. */ }
      });
    }
  }
  if (pageTitle && (isLogin || isRegistration)) {
    const subtitle = document.createElement('p');
    subtitle.className = 'sg-subtitle';
    subtitle.textContent = isLogin
      ? 'Inicia sesión para acceder a tu espacio de trabajo.'
      : 'Comienza a gestionar tu negocio.';
    pageTitle.insertAdjacentElement('afterend', subtitle);
  }
});

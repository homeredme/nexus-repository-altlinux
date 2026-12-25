Ext.define('NX.coreui.view.repository.facet.AltlinuxFacet', {
  extend: 'Ext.form.FieldContainer',
  alias: 'widget.nx-coreui-repository-altlinux-facet',

  initComponent: function() {
    var me = this;

    me.items = [
      {
        xtype: 'fieldset',
        cls: 'nx-form-section',
        title: 'ALT Linux (apt-rpm)',
        items: [
          {
            xtype: 'textfield',
            name: 'attributes.altlinux.suite',
            fieldLabel: 'Suite / Archive',
            helpText: 'Ветка для Suite, Codename и Archive в release (например, p10, p11, sisyphus; если пусто — имя репозитория)',
            allowBlank: true
          },
          {
            xtype: 'textfield',
            name: 'attributes.altlinux.defaultComponent',
            fieldLabel: 'Default component',
            helpText: 'Компонент по умолчанию для POST /{arch}/base/rebuild (например, classic)',
            allowBlank: false,
            value: 'classic'
          },
          {
            xtype: 'numberfield',
            name: 'attributes.altlinux.debounceSeconds',
            fieldLabel: 'Index debounce (seconds)',
            helpText: 'Задержка пересчёта pkglist после последнего PUT или DELETE',
            allowBlank: false,
            allowDecimals: false,
            minValue: 1,
            maxValue: 300,
            value: 10
          },
          {
            xtype: 'filefield',
            itemId: 'gpgKeyFile',
            fieldLabel: 'Load GPG key file',
            helpText: 'Выберите приватный ключ (.asc или бинарный .gpg) — содержимое подставится в поле ниже',
            buttonText: 'Browse...',
            submitValue: false,
            listeners: {
              change: function(field) {
                var inputEl = field.fileInputEl && field.fileInputEl.dom;
                if (!inputEl || !inputEl.files || !inputEl.files.length) {
                  return;
                }
                var file = inputEl.files[0];
                var target = field.up('fieldset').down('[name="attributes.altlinux.gpgKeypair"]');
                var reader = new FileReader();
                reader.onload = function(evt) {
                  var bytes = new Uint8Array(evt.target.result);
                  var header = String.fromCharCode.apply(null, bytes.subarray(0, 27));
                  if (header.indexOf('-----BEGIN PGP') === 0) {
                    target.setValue(new TextDecoder('utf-8').decode(bytes));
                  }
                  else {
                    var binary = '';
                    for (var i = 0; i < bytes.length; i++) {
                      binary += String.fromCharCode(bytes[i]);
                    }
                    target.setValue('base64:' + btoa(binary));
                  }
                };
                reader.readAsArrayBuffer(file);
              }
            }
          },
          {
            xtype: 'textarea',
            name: 'attributes.altlinux.gpgKeypair',
            fieldLabel: 'Signing GPG private key',
            helpText: 'ASCII-armored приватный ключ (-----BEGIN PGP PRIVATE KEY BLOCK-----) или base64:...',
            height: 140,
            allowBlank: true,
            inputAttrTpl: 'spellcheck="false" style="font-family:monospace;font-size:11px;"'
          },
          {
            xtype: 'textfield',
            name: 'attributes.altlinux.gpgPassphrase',
            fieldLabel: 'GPG key passphrase',
            helpText: 'Пароль от приватного ключа (оставьте пустым, если ключ без пароля)',
            inputType: 'password',
            allowBlank: true
          }
        ]
      }
    ];

    me.callParent();
  }
});

Ext.define('NX.coreui.view.repository.recipe.AltlinuxHosted', {
  extend: 'NX.coreui.view.repository.RepositorySettingsForm',
  alias: 'widget.nx-coreui-repository-altlinux-hosted',

  initComponent: function() {
    var me = this;

    me.items = [
      { xtype: 'nx-coreui-repository-storage-facet' },
      { xtype: 'nx-coreui-repository-storage-hosted-facet' },
      { xtype: 'nx-coreui-repository-altlinux-facet' },
      { xtype: 'nx-coreui-repository-cleanup-policy-facet' }
    ];

    me.callParent();
  }
});

(function() {
  function installAltlinuxRepoLink() {
    var repoUrls = NX.coreui && NX.coreui.util && NX.coreui.util.RepositoryUrls;
    if (!repoUrls || typeof repoUrls.asRepositoryLink !== 'function') {
      return false;
    }
    if (repoUrls.__altlinuxPatched) {
      return true;
    }

    var origAsRepositoryLink = repoUrls.asRepositoryLink;
    repoUrls.asRepositoryLink = function(assetModel) {
      if (assetModel && assetModel.get && assetModel.get('format') === 'altlinux') {
        var repoName = assetModel.get('repositoryName');
        var assetName = (assetModel.get('name') || '').replace(/^\/+/, '');
        var url = NX.util.Url.urlOf('repository/' + repoName + '/' + assetName);
        return '<a href="' + Ext.String.htmlEncode(url) + '">' + Ext.String.htmlEncode(url) + '</a>';
      }
      return origAsRepositoryLink.apply(this, arguments);
    };
    repoUrls.__altlinuxPatched = true;
    return true;
  }

  if (!installAltlinuxRepoLink()) {
    var attempts = 0;
    var timer = setInterval(function() {
      attempts += 1;
      if (installAltlinuxRepoLink() || attempts >= 100) {
        clearInterval(timer);
      }
    }, 200);
  }
})();

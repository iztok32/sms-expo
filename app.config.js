// Dopolni app.json. SMS_ALLOW_HTTP=1 ob gradnji dovoli http:// (preizkus s strežnikom v lokalnem
// omrežju, npr. php artisan serve). Privzeto izdajna različica dovoli samo https://.
module.exports = ({ config }) => {
  if (process.env.SMS_ALLOW_HTTP !== '1') {
    return config;
  }

  return {
    ...config,
    plugins: config.plugins.map((plugin) =>
      Array.isArray(plugin) && plugin[0] === 'expo-build-properties'
        ? [plugin[0], { ...plugin[1], android: { ...plugin[1].android, usesCleartextTraffic: true } }]
        : plugin,
    ),
  };
};

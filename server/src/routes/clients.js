// server/src/routes/clients.js
const express = require('express');
const router = express.Router();

// Простой эндпоинт для проверки, что API работает.
// В реальном приложении здесь может быть список клиентов из БД.
router.get('/list', (req, res) => {
  res.json({ message: 'Clients API is working' });
});

module.exports = router;

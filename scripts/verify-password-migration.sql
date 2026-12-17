SELECT COUNT(*) AS active_users,
       COALESCE(SUM(CASE WHEN password LIKE '{argon2}%' THEN 1 ELSE 0 END), 0) AS argon2_hashes,
       COALESCE(SUM(CASE WHEN password NOT LIKE '{argon2}%' AND LENGTH(password) IN (40, 128) THEN 1 ELSE 0 END), 0) AS legacy_hashes,
       COALESCE(SUM(CASE WHEN password NOT LIKE '{argon2}%' AND LENGTH(password) NOT IN (40, 128) THEN 1 ELSE 0 END), 0) AS other_hashes
FROM users
WHERE retired = false;

SELECT user_id,
       username,
       LENGTH(password) AS hash_length,
       CASE
           WHEN password LIKE '{argon2}%' THEN 'argon2'
           WHEN LENGTH(password) IN (40, 128) THEN 'legacy'
           ELSE 'other'
       END AS hash_type
FROM users
WHERE retired = false
  AND password NOT LIKE '{argon2}%'
ORDER BY user_id;

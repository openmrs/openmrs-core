/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.db.hibernate;

import java.sql.Timestamp;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.openmrs.User;
import org.openmrs.UserSecurityState;
import org.openmrs.api.context.Context;
import org.openmrs.api.db.DAOException;
import org.openmrs.api.db.UserSecurityStateDAO;
import org.openmrs.util.UuidUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

/**
 * Hibernate implementation of {@link UserSecurityStateDAO}. Entries are read and written with
 * native SQL, so they never pass through the session or second-level cache. Every write, deletes
 * included, first locks the user's row in the users table, so that a caller which goes on to write
 * that row, like a purge or a password change, cannot deadlock with the login attempt counting in
 * {@link HibernateContextDAO#authenticate(String, String)}, which locks the user's row first. A
 * conditional write then compares the current value in Java (so the comparison is exact on every
 * database, whatever the column's collation), which serializes the writes for one user without
 * blocking other users.
 * <p>
 * Removing an entry empties its value and keeps the row, and an entry with an empty value is
 * treated as missing. Deleting the row instead would let failed logins of different users deadlock:
 * InnoDB keeps a deleted row for a while, and inserting the same key again before it is gone locks
 * the gap up to the next user's entry. Only {@link #deleteAll(Integer)} deletes rows, because it is
 * followed by the deletion of the user.
 *
 * @since 3.0.0, 2.9.0
 */
@Repository("userSecurityStateDAO")
public class HibernateUserSecurityStateDAO implements UserSecurityStateDAO {

	private final SessionFactory sessionFactory;

	@Autowired
	public HibernateUserSecurityStateDAO(SessionFactory sessionFactory) {
		this.sessionFactory = sessionFactory;
	}

	/**
	 * @see UserSecurityStateDAO#getValue(Integer, String)
	 */
	@Override
	public String getValue(Integer userId, String property) {
		String value = select("select property_value from user_security_state where user_id = ?1 and property = ?2", userId,
		    property);
		return isMissing(value) ? null : value;
	}

	/**
	 * @see UserSecurityStateDAO#setValue(Integer, String, String)
	 */
	@Override
	public void setValue(Integer userId, String property, String value) {
		lockUser(userId);
		String current = getValueForUpdate(userId, property);
		if (isMissing(current)) {
			create(userId, property, current, value);
		} else {
			update(userId, property, value);
		}
	}

	/**
	 * @see UserSecurityStateDAO#compareAndSet(Integer, String, String, String)
	 */
	@Override
	public boolean compareAndSet(Integer userId, String property, String expectedValue, String newValue) {
		lockUser(userId);
		String current = getValueForUpdate(userId, property);
		if (expectedValue == null) {
			if (!isMissing(current)) {
				return false;
			}
			create(userId, property, current, newValue);
			return true;
		}
		if (isMissing(current) || !expectedValue.equals(current)) {
			return false;
		}
		update(userId, property, newValue);
		return true;
	}

	/**
	 * @see UserSecurityStateDAO#deleteIfValueMatches(Integer, String, String)
	 */
	@Override
	public boolean deleteIfValueMatches(Integer userId, String property, String expectedValue) {
		lockUser(userId);
		String current = getValueForUpdate(userId, property);
		if (isMissing(current) || !expectedValue.equals(current)) {
			return false;
		}
		clear(userId, property);
		return true;
	}

	/**
	 * @see UserSecurityStateDAO#delete(Integer, String)
	 */
	@Override
	public boolean delete(Integer userId, String property) {
		lockUser(userId);
		if (isMissing(getValueForUpdate(userId, property))) {
			return false;
		}
		clear(userId, property);
		return true;
	}

	/**
	 * @see UserSecurityStateDAO#increment(Integer, String)
	 */
	@Override
	public long increment(Integer userId, String property) {
		lockUser(userId);
		String current = getValueForUpdate(userId, property);
		if (isMissing(current)) {
			create(userId, property, current, "1");
			return 1;
		}
		long next;
		try {
			next = Math.incrementExact(Long.parseLong(current));
		} catch (NumberFormatException | ArithmeticException e) {
			throw new DAOException("The user security state entry " + property + " of user " + userId + " holds the value "
			        + current + ", which cannot be incremented", e);
		}
		update(userId, property, String.valueOf(next));
		return next;
	}

	/**
	 * @see UserSecurityStateDAO#deleteAll(Integer)
	 */
	@Override
	public void deleteAll(Integer userId) {
		lockUser(userId);
		mutation("delete from user_security_state where user_id = ?1").setParameter(1, userId).executeUpdate();
	}

	private Session session() {
		return sessionFactory.getCurrentSession();
	}

	private NativeQuery<?> mutation(String sql) {
		return session().createNativeQuery(sql).addSynchronizedEntityClass(UserSecurityState.class);
	}

	private String select(String sql, Integer userId, String property) {
		return (String) session().createNativeQuery(sql).addScalar("property_value", StandardBasicTypes.STRING)
		        .addSynchronizedEntityClass(UserSecurityState.class).setParameter(1, userId).setParameter(2, property)
		        .uniqueResult();
	}

	private void lockUser(Integer userId) {
		session().flush();
		Integer lockedUserId = (Integer) session()
		        .createNativeQuery("select user_id from users where user_id = ?1 for update")
		        .addScalar("user_id", StandardBasicTypes.INTEGER).addSynchronizedEntityClass(User.class)
		        .setParameter(1, userId).uniqueResult();
		if (lockedUserId == null) {
			throw new DAOException("No user with id " + userId);
		}
	}

	/**
	 * @return the stored value, empty when the entry was removed, or null when there is no row
	 */
	private String getValueForUpdate(Integer userId, String property) {
		return select("select property_value from user_security_state where user_id = ?1 and property = ?2 for update",
		    userId, property);
	}

	private static boolean isMissing(String value) {
		return value == null || value.isEmpty();
	}

	/**
	 * Creates an entry that is missing, reusing the row of a removed one.
	 */
	private void create(Integer userId, String property, String current, String value) {
		if (current == null) {
			insert(userId, property, value);
		} else {
			restore(userId, property, value);
		}
	}

	/**
	 * Removes the entry but keeps its row. The row must not go on referencing the users who wrote the
	 * entry, or the foreign keys would prevent purging them.
	 */
	private void clear(Integer userId, String property) {
		mutation("update user_security_state set property_value = '', creator = null, changed_by = null, date_changed = ?1 "
		        + "where user_id = ?2 and property = ?3").setParameter(1, now()).setParameter(2, userId)
		        .setParameter(3, property).executeUpdate();
	}

	private void restore(Integer userId, String property, String value) {
		mutation("update user_security_state set property_value = ?1, creator = ?2, date_created = ?3, changed_by = null, "
		        + "date_changed = null where user_id = ?4 and property = ?5").setParameter(1, value)
		        .setParameter(2, actorUserId(), StandardBasicTypes.INTEGER).setParameter(3, now()).setParameter(4, userId)
		        .setParameter(5, property).executeUpdate();
	}

	private void insert(Integer userId, String property, String value) {
		mutation("insert into user_security_state (uuid, user_id, property, property_value, creator, date_created) "
		        + "values (?1, ?2, ?3, ?4, ?5, ?6)").setParameter(1, UuidUtil.newUuidString()).setParameter(2, userId)
		        .setParameter(3, property).setParameter(4, value)
		        .setParameter(5, actorUserId(), StandardBasicTypes.INTEGER).setParameter(6, now()).executeUpdate();
	}

	private void update(Integer userId, String property, String value) {
		mutation("update user_security_state set property_value = ?1, changed_by = ?2, date_changed = ?3 "
		        + "where user_id = ?4 and property = ?5").setParameter(1, value)
		        .setParameter(2, actorUserId(), StandardBasicTypes.INTEGER).setParameter(3, now()).setParameter(4, userId)
		        .setParameter(5, property).executeUpdate();
	}

	private Integer actorUserId() {
		User actor = Context.getAuthenticatedUser();
		return actor == null ? null : actor.getUserId();
	}

	private Timestamp now() {
		return new Timestamp(System.currentTimeMillis());
	}
}

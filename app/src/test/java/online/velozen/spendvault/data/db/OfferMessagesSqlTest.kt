package online.velozen.spendvault.data.db

import org.junit.Assert.assertEquals
import org.junit.Test
import java.sql.DriverManager

/** Runs [OFFER_MESSAGES_SQL] on an in-memory stock SQLite (the columns it uses only). */
class OfferMessagesSqlTest {

    @Test fun newestOffersOfVisibleThreads() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { st ->
                st.executeUpdate("CREATE TABLE messages (id INTEGER, threadId INTEGER, timestamp INTEGER, direction TEXT, category TEXT)")
                st.executeUpdate("CREATE TABLE conversations (threadId INTEGER, category TEXT, isArchived INTEGER, isBlocked INTEGER)")
                st.executeUpdate(
                    "INSERT INTO conversations VALUES (1,'OFFERS',0,0), (2,'OFFERS',1,0), (3,'OFFERS',0,1), (4,'SPAM',0,0), " +
                        "(5,'BILLS',0,0), (6,NULL,0,0)",
                )
                st.executeUpdate(
                    "INSERT INTO messages VALUES (1,1,100,'IN','OFFERS'), (2,1,300,'IN','OFFERS'), (3,2,400,'IN','OFFERS'), " +
                        "(4,3,400,'IN','OFFERS'), (5,4,400,'IN','OFFERS'), (6,5,200,'IN','OFFERS'), (7,5,500,'IN','BILLS'), " +
                        "(8,1,500,'OUT','OFFERS'), (9,6,300,'IN','OFFERS')",
                )
            }
            fun ids(limit: Int) = conn.prepareStatement(OFFER_MESSAGES_SQL).use { st ->
                st.setInt(1, limit)
                st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getInt("id")) } }
            }
            assertEquals(listOf(9, 2, 6, 1), ids(limit = 10))
            assertEquals(listOf(9, 2), ids(limit = 2))
        }
    }
}

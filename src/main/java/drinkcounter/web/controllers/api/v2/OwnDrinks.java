package drinkcounter.web.controllers.api.v2;

import drinkcounter.DrinkLog;
import drinkcounter.Promilles;
import drinkcounter.UserAccounts;
import drinkcounter.model.Drink;
import java.util.Date;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Adding, changing and removing the signed-in user's own drinks, each answered with the profile
 * the change leaves. One transaction covers the change and the answer, so the user is read once.
 */
@Service
public class OwnDrinks {

    private final DrinkLog drinkLog;
    private final UserAccounts userAccounts;
    private final Promilles promilles;

    public OwnDrinks(DrinkLog drinkLog, UserAccounts userAccounts, Promilles promilles) {
        this.drinkLog = drinkLog;
        this.userAccounts = userAccounts;
        this.promilles = promilles;
    }

    /** A null time means now. */
    @Transactional
    public OwnDrinksDTO add(int userId, Date at, float grams) {
        Drink drink = drinkLog.record(userId, at, grams);
        return OwnDrinksDTO.of(drink, promilles.of(userAccounts.get(userId)));
    }

    @Transactional
    public OwnDrinksDTO change(int userId, int drinkId, float grams) {
        Drink drink = drinkLog.correctAlcohol(userId, drinkId, grams);
        return OwnDrinksDTO.of(drink, promilles.of(userAccounts.get(userId)));
    }

    @Transactional
    public OwnDrinksDTO remove(int userId, int drinkId) {
        drinkLog.undo(userId, drinkId);
        return OwnDrinksDTO.of(null, promilles.of(userAccounts.get(userId)));
    }
}
